import FTWDemo
import FTWKit
import SwiftUI

/// The Charging tab (HannesB's design, Fredrik, 5 Dec 2026), in a home with
/// a charger. At the top the car's clock: the plan's twelve hours with the
/// car's planned charge, its level and goal, and the price (`CarDialCard`).
/// Under it Plan · Charge now · Pause as one segmented row with the receipt
/// log under it (SENT ▸ ACCEPTED ▸ MEASURED ▸ CONFIRMED, each slot lit on
/// its own evidence), then the goal in a card with what the plan expects
/// the charge to cost, and the level by hand one tap away. The screen shows
/// intent at once and a result only once the box has confirmed it. On an
/// owner's phone "Only spare solar" stands with the goal. Charge now opens
/// its own sheet (`ChargeNowSheet`): speed, time and the home battery's
/// help before Start, all in one place.
///
/// On a box that keeps cars the car comes first: the pill in the bar names
/// it and, with more than one car, is a menu of them all, so a car that is
/// away is one tap from its goal (xorath, 14 Nov 2026). On a box without
/// cars, or for a plug-in the box cannot name, the charger is shown, as
/// before.
struct CarView: View {
    let app: AppModel
    let home: HomeModels
    /// The car or the charger shown, by its id; nil for the first.
    @Binding var pick: String?
    @State private var goalCarID: String?
    @State private var editingGoal = false
    /// A finger on the clock or the chart: the page holds still.
    @State private var clockHolds = false
    /// Whether the page asks for the level now.
    @State private var levelAsked = false
    @State private var clockTouch = DialTouch()
    /// Clock or chart, kept on this phone. `-FTWCarStyle lanes` at launch
    /// holds it.
    @AppStorage(PlanStyle.carKey) private var style: PlanStyle = .dial
    /// The rest of the goal and the charger's settings, one tap from a
    /// page that fits one screen.
    @State private var showingMore = false
    /// Charge now's sheet.
    @State private var chargingNow = false
    /// The page's height between the bar and the tab menu.
    @State private var height: CGFloat = 0
    @Environment(\.dynamicTypeSize) private var typeSize

    /// How far under the bar the page's content starts.
    static let inset: CGFloat = 8
    @Environment(\.tabEntry) private var tabEntry

    private var model: LoadpointsModel { home.loadpoints }
    private var cars: CarsModel { home.cars }

    /// The pick while it names a car or a charger the box still has: a
    /// pick of a car since removed is none, so the view falls back.
    private var known: String? {
        guard let pick, cars.car(pick) != nil || model.points.contains(where: { $0.id == pick }) else { return nil }
        return pick
    }

    /// On a box that keeps cars, the car this view is about: the one named,
    /// the one on the charger named, or the first, unless a charger asks
    /// which car is on it. Nil for a plug-in the box cannot name.
    private var car: Car? {
        guard cars.keepsCars else { return nil }
        let pick = known
        if let c = cars.car(pick) { return c }
        if let pick, let lp = model.points.first(where: { $0.id == pick }) { return cars.car(on: lp) }
        guard pick == nil, cars.asking.isEmpty else { return nil }
        if let plugged = model.points.first(where: \.pluggedIn), let c = cars.car(on: plugged) { return c }
        return cars.ordered.first
    }

    /// The charger: the car's while it is on one; else the one named or the
    /// first, as before cars.
    private var lp: Loadpoint? {
        if let car { return cars.charger(of: car) }
        if cars.keepsCars, known == nil, let asking = cars.asking.first { return asking }
        return known.flatMap { want in model.points.first { $0.id == want } } ?? model.points.first(where: \.pluggedIn) ?? model.points.first
    }

    /// Whoever may change the goal: the car's, or the charger's schedule.
    private var canEditGoal: Bool { car != nil ? cars.canControl : home.site.canConfigure }

    /// The car's clock, or its chart; over it, which car is on the charger
    /// when the box asks, or that the box cannot name it; under it, what
    /// the charger does. On a page that fits one screen the box's receipt
    /// for the bar stands here too, in the clock's legend's place or at the
    /// chart's foot, so the bar under it holds still when the box answers.
    @ViewBuilder private func picture(car: Car?, lp: Loadpoint?, room: CGFloat?) -> some View {
        let fits = room != nil
        // On an iPhone SE the question about the level leaves the clock
        // too small to read, so it takes the clock's place while it stands.
        let crowded = levelAsked && (room ?? .infinity) < 600
        VStack(alignment: .leading, spacing: 12) {
            if let lp, cars.keepsCars, lp.chargerCar?.asking == true {
                WhichCar(lp: lp, cars: cars, canChoose: cars.canControl)
                    .padding(.horizontal, 4)
            }
            if car == nil, let lp, cars.keepsCars, cars.unnamed(lp), lp.chargerCar?.asking != true {
                VisitorLine()
                    .padding(.horizontal, 4)
            }
            if !typeSize.isAccessibilitySize {
                LevelAskCard(car: car, lp: lp, home: home, fills: crowded, shown: $levelAsked)
            }
            if crowded {
                // The question has the room; the picture comes back with
                // the level.
            } else if style == .lanes, let lp {
                CarChart(lp: lp, home: home)
            } else {
                CarClock(home: home, car: car, lp: lp, holds: $clockHolds, touch: clockTouch, receipt: fits)
            }
            // The notes end the picture, so the clock gives them room and
            // the buttons under it hold still.
            CarNotes(car: car, lp: lp, home: home)
                .padding(.horizontal, 4)
            // The clock holds the receipt itself, unless the question has
            // its place.
            if fits, style == .lanes || crowded, let lp {
                HoldReceipt(lp: lp, model: model)
            }
        }
    }

    /// Under the picture: Plan · Charge now · Pause, and the goal. On a page
    /// that fits one screen the goal's card ends in More, which holds the
    /// rest; where the page scrolls it all stands here.
    @ViewBuilder private func foot(car: Car?, lp: Loadpoint?, editGoal: (() -> Void)?, fits: Bool) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            if let lp, lp.pluggedIn, home.site.canConfigure {
                ControlBar(lp: lp, model: model, editGoal: editGoal, chargeNow: { chargingNow = true }, receiptUnder: !fits)
                    .disabled(!home.site.heardFromBox)
            }
            // At the accessibility sizes the question is a screen of its
            // own, so it waits under the buttons and they stay in reach.
            if typeSize.isAccessibilitySize {
                LevelAskCard(car: car, lp: lp, home: home, fills: false, shown: $levelAsked)
            }
            GoalCard(car: car, lp: lp, home: home, editing: $editingGoal, goalCarID: $goalCarID,
                     part: fits ? .head : .all, chargeNow: { chargingNow = true }, more: fits ? { showingMore = true } : nil)
            if !fits { rest(car: car, lp: lp) }
        }
    }

    /// The level by hand and the demo's own controls.
    @ViewBuilder private func rest(car: Car?, lp: Loadpoint?) -> some View {
        ManualLevel(car: car, lp: lp, home: home)
        if app.isDemo, let demo = lp ?? model.points.first {
            DemoBlock(lp: demo, model: model)
                .padding(.horizontal, 4)
                .padding(.top, 16)
        }
    }

    /// More, as a sheet: the goal's bar with what the charge costs and
    /// Only spare solar, then the rest. It scrolls.
    private func more(car: Car?, lp: Loadpoint?) -> some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    GoalCard(car: car, lp: lp, home: home, editing: $editingGoal, goalCarID: $goalCarID, part: .rest)
                    rest(car: car, lp: lp)
                }
                .padding(16)
                .frame(maxWidth: 640, alignment: .leading)
                .frame(maxWidth: .infinity)
            }
            .background(Theme.ground)
            .navigationTitle(car?.shownName ?? lp.map(CarText.chargerName) ?? HomeTab.car.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(L("Done")) { showingMore = false }
                        .accessibilityIdentifier("car.more.done")
                }
            }
        }
        // Whole height, where it scrolls as a page does. At half height on
        // iOS 27 a swipe neither raised the sheet nor scrolled it, and its
        // foot stayed out of reach.
        .presentationDetents([.large])
        .presentationBackground(Theme.ground)
    }

    var body: some View {
        let car = self.car
        let lp = self.lp
        let editGoal: (() -> Void)? = canEditGoal ? { editingGoal = true } : nil
        let room = FitColumn.room(height, inset: Self.inset, typeSize: typeSize)
        ScrollView {
            Group {
                if car != nil || lp != nil {
                    FitColumn(room: room, least: style == .dial ? 220 : 0) {
                        picture(car: car, lp: lp, room: room)
                            .transition(.opacity)
                        foot(car: car, lp: lp, editGoal: editGoal, fits: room != nil)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                } else if model.loaded {
                    Text(L("This box has no charger."))
                        .foregroundStyle(Theme.ink2)
                        .padding(4)
                } else {
                    Placeholder()
                        .padding(.horizontal, 4)
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, Self.inset)
            .frame(maxWidth: 640, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .onGeometryChange(for: CGFloat.self) { FitColumn.height($0) } action: { height = $0 }
        .scrollDisabled(clockHolds)
        .topOnEntry()
        // Always, so a pull refreshes while it all fits.
        .scrollBounceBehavior(.always, axes: .vertical)
        // Every touch, beside the scroll, for the clock and the chart: a
        // finger on the clock's ring or its goal, or on the chart, stops
        // the page moving.
        .simultaneousGesture(
            DragGesture(minimumDistance: 0, coordinateSpace: .global)
                .onChanged { clockTouch.change($0) }
                .onEnded { _ in clockTouch.end() }
        )
        .environment(\.chartPage, ChartPage(holds: $clockHolds, touch: clockTouch))
        .background(Theme.ground)
        .toolbar {
            if car != nil || lp != nil {
                ToolbarItem(placement: .topBarTrailing) {
                    CarPill(car: car, lp: lp, cars: cars, model: model, pick: $pick)
                }
            }
            if lp != nil {
                ToolbarItem(placement: .topBarTrailing) {
                    PlanStylePicker(style: $style, id: "car.style")
                }
            }
        }
        .animation(Theme.spring, value: model.points)
        .animation(Theme.spring, value: cars.cars)
        .navigationTitle(HomeTab.car.title)
        .navigationBarTitleDisplayMode(.inline)
        // The tab's pull: the chargers and the cars are asked for again
        // with everything else on screen.
        .refreshable { await app.pulled() }
        .onAppear {
            model.activate()
            cars.activate()
            model.watchPlan()
            home.prices.activate()
            // The clock draws the plan's prices and each charger's slots,
            // which come with the box's plan.
            home.nodes.plan.activate()
            LaunchClock.mark("first content")
        }
        .onDisappear {
            model.unwatchPlan()
            model.deactivate()
            cars.deactivate()
            home.prices.deactivate()
            home.nodes.plan.deactivate()
        }
        .sheet(isPresented: $showingMore) {
            more(car: car, lp: lp)
        }
        .sheet(isPresented: $chargingNow) {
            if let lp {
                ChargeNowSheet(lp: lp, model: model, surplusOnly: car.map { cars.surplusOnly($0) } ?? model.surplusOnly(lp), hasBattery: home.site.socPercent != nil,
                               reachable: home.site.heardFromBox, nowMs: home.site.minuteMs)
            }
        }
        #if DEBUG
        // For screenshots: `-FTWCarScroll goal` or `level` opens More,
        // where the goal's bar and the level by hand are.
        .task {
            guard UserDefaults.standard.string(forKey: "FTWCarScroll") != nil else { return }
            try? await Task.sleep(for: .seconds(2))
            showingMore = true
        }
        #endif
        .onChange(of: pick) { _, newPick in
            goalCarID = newPick
        }
        // Charging chosen again shows the picked car's goal (HannesB, docs/01).
        .onChange(of: tabEntry) { goalCarID = nil }
        .sheet(isPresented: $editingGoal) {
            let sheetCar = goalCarID.flatMap { cars.car($0) } ?? car
            if let sheetCar {
                if cars.keepsGoals {
                    GoalWeekSheet(cars: cars, car: sheetCar, zone: model.zone, mode: Self.sheetMode)
                } else {
                    GoalEditor(cars: cars, car: sheetCar, zone: model.zone)
                }
            } else if let lp {
                GoalEditor(model: model, lp: lp)
            }
        }
        #if DEBUG
        // For screenshots: `-FTWGoalSheet YES` opens Change once the car
        // has its goals; `week` or `once` opens it on that choice.
        .task {
            guard let open = UserDefaults.standard.string(forKey: "FTWGoalSheet"), !open.isEmpty else { return }
            try? await Task.sleep(for: .seconds(UserDefaults.standard.object(forKey: "FTWGoalDrag") == nil ? 3 : 13))
            if canEditGoal { editingGoal = true }
        }
        #endif
    }

    /// The sheet's choice on open: its own unless a screenshot asks.
    private static var sheetMode: GoalWeekSheet.Mode? {
        #if DEBUG
        switch UserDefaults.standard.string(forKey: "FTWGoalSheet") {
        case "week": return .week
        case "once": return .once
        default: return nil
        }
        #else
        return nil
        #endif
    }
}

// MARK: The pill

/// The car's name and what it does, top right: "Tesla · Plugged in" with
/// a dot in the car's colour while it is on a charger. With more than one
/// car, or more than one charger on a box without cars, it is a menu of
/// them all.
private struct CarPill: View {
    let car: Car?
    let lp: Loadpoint?
    let cars: CarsModel
    let model: LoadpointsModel
    @Binding var pick: String?

    var body: some View {
        let online = onlineNames
        let plugged = lp?.pluggedIn == true
        let label = HStack(spacing: 6) {
            if online.count >= 2 {
                HStack(spacing: 8) {
                    ForEach(Array(online.prefix(2).enumerated()), id: \.offset) { _, name in
                        HStack(spacing: 5) {
                            Circle()
                                .fill(Theme.live)
                                .frame(width: 7, height: 7)
                            Text(name)
                                .font(.footnote.weight(.semibold))
                                .foregroundStyle(Theme.ink)
                                .lineLimit(1)
                        }
                    }
                }
            } else {
                Circle()
                    .fill(plugged ? Theme.live : Theme.ink3)
                    .frame(width: 7, height: 7)
                Text(text)
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(Theme.ink)
                    .lineLimit(1)
            }
            if many {
                Image(systemName: "chevron.down")
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(Theme.ink2)
            }
        }
        .dynamicTypeSize(...DynamicTypeSize.xxLarge)
        .fixedSize()
        if many {
            Menu {
                if cars.keepsCars {
                    ForEach(cars.ordered) { other in
                        Button { withAnimation(Theme.spring) { pick = other.id } } label: {
                            if other.id == car?.id { Label(other.shownName, systemImage: "checkmark") } else { Text(other.shownName) }
                        }
                        .accessibilityIdentifier("car.pick.\(other.id)")
                    }
                } else {
                    ForEach(model.points) { other in
                        Button { withAnimation(Theme.spring) { pick = other.id } } label: {
                            if other.id == lp?.id { Label(CarText.chargerName(other), systemImage: "checkmark") } else { Text(CarText.chargerName(other)) }
                        }
                    }
                }
            } label: { label }
            .accessibilityLabel(text)
            .accessibilityHint(C("Show another car"))
            .accessibilityIdentifier("car.pick")
        } else {
            label
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier("car.name")
        }
    }

    private var many: Bool { cars.keepsCars ? cars.cars.count > 1 : model.points.count > 1 }

    private var onlineNames: [String] {
        let plugged = model.points.filter(\.pluggedIn)
        if cars.keepsCars {
            return plugged.map { p in
                cars.car(on: p)?.shownName ?? CarText.chargerName(p)
            }
        }
        return plugged.map(CarText.chargerName)
    }

    private var text: String {
        guard lp?.pluggedIn == true else { return C("Not plugged in") }
        return car?.shownName ?? lp.map(CarText.chargerName) ?? C("Car")
    }
}

// MARK: The clock

/// What Charging reads from each reading, kept while its tab is behind
/// another (`Kept`).
private struct CarReading {
    var level: (pct: Double, guessed: Bool)?
    var readiness: EVText.Readiness?
    var power: (watts: Double, live: Bool)?
    var otherLevelPct: Double?

    /// The car's level: its own on a box with cars, else the charger's.
    @MainActor
    static func level(_ car: Car?, _ lp: Loadpoint?, cars: CarsModel, model: LoadpointsModel) -> (pct: Double, guessed: Bool)? {
        car.flatMap { cars.level($0).map { ($0.pct, $0.guessed) } }
            ?? lp.flatMap { model.level($0).map { ($0.pct, $0.origin == .assumed || $0.origin == .unconfirmed) } }
    }
}

/// The clock with what it needs, apart from the page, so a reading or a
/// minute redraws this and not the cards under it.
private struct CarClock: View {
    let home: HomeModels
    let car: Car?
    let lp: Loadpoint?
    @Binding var holds: Bool
    let touch: DialTouch
    /// The bar's receipt in the legend's place while it shows, on a page
    /// that fits one screen.
    var receipt = false
    @State private var memo = CarDialMemo()
    @State private var otherMemo = CarDialMemo()
    @State private var showOther = true
    @Environment(\.tabShown) private var shown
    /// Behind, the clock keeps what it read (`Kept`).
    @State private var kept = Kept<CarReading>()

    var body: some View {
        let model = home.loadpoints
        let cars = home.cars
        let site = home.site
        let minute = site.minuteMs
        let zone = model.zone
        let otherLP = model.points.first { $0.pluggedIn && $0.id != lp?.id }
        let otherCar = otherLP.flatMap { cars.car(on: $0) }
        let read = kept(shown) {
            CarReading(
                level: CarReading.level(car, lp, cars: cars, model: model),
                readiness: lp.flatMap { $0.pluggedIn ? model.readiness($0) : nil },
                power: model.carPower(lp),
                otherLevelPct: otherCar.flatMap { cars.level($0)?.pct } ?? otherLP.flatMap { model.level($0)?.pct }
            )
        }
        let level = read.level
        let schedule = car?.goal.map { CarsModel.schedule($0, nowMs: minute, zone: zone) } ?? (car == nil ? lp?.schedule : nil)
        let goalPct = schedule.flatMap(CarText.goalPct)
        let goalAt = schedule.map { AppWords.clock(minute: EVText.goalClock($0, at: Date(timeIntervalSince1970: minute / 1000), zone: zone)) }
        // The car's power, as Now marks it: the stream's while it is live,
        // else the charger's own figure, live only while its read stands.
        // Only a live reading lights the clock and says charging.
        let power = read.power
        let live = lp?.pluggedIn == true && power?.live == true
        let watts: Double? = power?.watts
        let now = LoadpointsModel.clockNow(lp, livePowerW: power.flatMap { $0.live ? $0.watts : nil })
        let clock: (slots: [CarDial.Slot], fromWindows: Bool) = lp.map { model.clockSlots($0) } ?? ([], false)
        let dial = memo.dial(home.nodes.planShare.entry, slots: clock.slots, fromWindows: clock.fromWindows, startPct: level?.pct, nowMs: minute)
        let otherName: String? = otherLP.map { otherCar?.shownName ?? CarText.chargerName($0) }
        let otherLevelPct = read.otherLevelPct
        let otherClock: (slots: [CarDial.Slot], fromWindows: Bool)? = otherLP.map { model.clockSlots($0) }
        let otherDial: CarDial? = otherClock.map {
            otherMemo.dial(home.nodes.planShare.entry, slots: $0.slots, fromWindows: $0.fromWindows, startPct: otherLevelPct, nowMs: minute)
        }
        let canGoal = car.map { _ in cars.canControl && site.heardFromBox } ?? (site.canConfigure && site.heardFromBox && lp?.schedule != nil)
        // As HannesB drew the middle: "20 → 80 %" while a plan works to the
        // goal, and "MAX 42 % 07:00" when the box says it falls short.
        let readiness = read.readiness
        let short = CarClockMiddle.short(readiness, zone: zone)
        let endPct = CarClockMiddle.end(plugged: lp?.pluggedIn == true, paused: now == .paused, goalPct: goalPct, short: short, planEnd: dial.endPct, readiness: readiness)
        // The drawing marks the departure whenever a goal stands, plugged in or
        // not (`depOn`), so it falls back on the schedule's next deadline.
        let departMs: Double? = {
            switch readiness {
            case .onTrack(_, let by)?, .short(_, _, let by)?: return by
            default: return schedule.map { EVText.nextDeadlineMs($0, nowMs: minute, zone: zone) }
            }
        }()
        VStack(spacing: 10) {
            CarDialCard(
                dial: dial,
                levelPct: level?.pct,
                guessed: level?.guessed ?? true,
                goalPct: goalPct,
                now: now,
                goalAt: goalAt,
                endPct: endPct,
                short: short,
                departMs: departMs,
                watts: watts.map(Flow.quantised),
                live: live,
                otherDial: otherDial,
                otherName: otherName,
                showOther: otherName != nil ? $showOther : nil,
                // The drag sets the next departure alone: off where no once
                // goal can stand for it.
                setGoal: canGoal && goalPct != nil && (car.map { cars.dragsGoal($0) } ?? true) ? { pct in
                    Task {
                        if let car {
                            await cars.setGoalTarget(car, pct: pct)
                        } else if let lp, let s = lp.schedule {
                            await model.saveGoal(lp, socPct: pct, clock: EVText.goalClock(s, at: Date(), zone: zone), recurring: s.recurring, days: s.days, zone: zone)
                        }
                    }
                } : nil,
                holds: $holds,
                touch: touch
            )
            // The legend keeps its height under the receipt, so the clock
            // gives up only what the receipt needs beyond it.
            let held = receipt && lp.map { HoldReceipt.shown($0, model) } == true
            ZStack(alignment: .top) {
                CarDialLegend(otherName: showOther ? otherName : nil)
                    .opacity(held ? 0 : 1)
                if held, let lp {
                    HoldReceipt(lp: lp, model: model)
                }
            }
            .animation(Theme.spring, value: held)
        }
        .onChange(of: otherLP?.id) { _, newID in
            if newID != nil { showOther = true }
        }
    }
}

/// The clock worked out once per plan, slots and minute, so a body that
/// runs again for any other reason reads it.
@MainActor
private final class CarDialMemo {
    private var key: (entry: PlanEntry, slots: [CarDial.Slot], fromWindows: Bool, startPct: Double?, minute: Double)?
    private var kept: CarDial?

    func dial(_ entry: PlanEntry, slots: [CarDial.Slot], fromWindows: Bool, startPct: Double?, nowMs: Double) -> CarDial {
        if let key, key.entry == entry, key.slots == slots, key.fromWindows == fromWindows, key.startPct == startPct, key.minute == nowMs, let kept { return kept }
        // The clock's time and price ring: the plan's prices alone, so the
        // battery's band and the sun stay on the plan's own dial.
        let prices = PlanEntry(battery: nil, charges: [], prices: entry.prices, currency: entry.currency, boxStale: entry.boxStale, timeZone: entry.timeZone)
        let d = CarDial(time: PlanDial(plan: prices, prices: nil, nowMs: nowMs), slots: slots, fromWindows: fromWindows, startPct: startPct)
        key = (entry, slots, fromWindows, startPct, nowMs)
        kept = d
        return d
    }
}

// MARK: What else the box says

/// Under the controls, only what is off or still on its way: the car's
/// limit under the goal, a charger out of date or held, the charger when
/// there are more, the tap that named the car and its receipt. HannesB's
/// drawing has no line here, so with nothing off there is none; the level's
/// origin is the clock's "≈", and whether the plan makes the goal is the
/// goal card's.
private struct CarNotes: View {
    let car: Car?
    let lp: Loadpoint?
    let home: HomeModels

    var body: some View {
        let model = home.loadpoints
        let cars = home.cars
        let site = home.site
        let zone = model.zone
        let notes = self.notes(model: model, cars: cars, site: site, zone: zone)
        let step = car.flatMap { car in lp.flatMap { cars.choice[$0.id] }.flatMap { $0.carID == car.id ? $0 : nil } }
        if !notes.isEmpty || step != nil {
            VStack(alignment: .leading, spacing: 4) {
                ForEach(notes.indices, id: \.self) { i in
                    Text(notes[i].text).foregroundStyle(notes[i].color)
                        .accessibilityIdentifier(notes[i].id)
                }
                if let step {
                    let said = cars.choiceText(step)
                    CommandReceipt(receipt: cars.choiceReceipt(step), text: said.text, tone: said.tone)
                        .padding(.top, 6)
                        .transition(.opacity)
                }
            }
            .font(.footnote)
            .foregroundStyle(Theme.ink2)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.top, 12)
        }
    }

    private func notes(model: LoadpointsModel, cars: CarsModel, site: SiteModel, zone: TimeZone) -> [(text: String, color: Color, id: String)] {
        var out: [(text: String, color: Color, id: String)] = []
        // A level a quarter hour old says how old: every reading carries its age.
        if let car, let level = cars.level(car), let note = CarText.ageNote(level, nowMs: site.minuteMs, zone: zone) {
            out.append((note, Theme.ink2, "car.origin"))
        } else if car == nil, let lp, let level = model.level(lp), level.origin == .carEarlier {
            out.append((EVText.origin(level, zone: zone), Theme.ink2, "car.origin"))
        }
        if let car {
            let goalPct = car.goal.map { CarsModel.schedule($0, nowMs: site.minuteMs, zone: zone) }.flatMap(CarText.goalPct)
            if let limit = CarText.limit(car, goalPct: goalPct) { out.append((limit, Theme.ink2, "")) }
            if let note = cars.staleNote { out.append((note, Theme.alarm, "")) }
        }
        if let lp {
            if model.points.count > 1 { out.append((CarText.charger(lp), Theme.ink2, "car.charger")) }
            if let note = EVText.statusNote(lp, zone: zone) { out.append((note, Theme.ink, "")) }
            // What ends by itself, and when; a battery that would not help
            // says why, since the sheet that asked has closed.
            if let ends = ChargeText.endsNote(lp, zone: zone) { out.append((ends, Theme.ink2, "car.ends")) }
            if let said = model.outcome(boost: lp), said.tone == .failed { out.append((said.text, Theme.alarm, "car.battery.refused")) }
            if let stale = staleNote(model) { out.append((stale.text, stale.warn ? Theme.alarm : Theme.ink2, "")) }
            if let c = lp.chargerCar, let note = CarText.identified(c, name: { cars.car($0)?.shownName }) { out.append((note, Theme.ink2, "")) }
        }
        return out
    }

    /// When the box said it: plainly when out of date, quietly when it is
    /// only a while ago. The chargers are not read on a timer.
    private func staleNote(_ model: LoadpointsModel) -> (text: String, warn: Bool)? {
        guard let at = model.readAtMs else { return model.stale ? (L("Waiting for your box."), true) : nil }
        if model.stale { return (model.error ?? AppWords.format("Last known %@.", AppWords.clock(at, zone: model.zone)), true) }
        if home.site.minuteMs - at > 60_000 { return (AppWords.format("Read at %@", AppWords.clock(at, zone: model.zone)), false) }
        return nil
    }
}

// MARK: The goal

/// The goal in a card: "80 % by 07:00" over its day, the car's level on a
/// bar with the goal marked, and Change. Under it, on an owner's phone,
/// "Only spare solar", and what the plan expects the charge to cost, as an
/// estimate, while the box says. Without a goal, FTW's suggestion one tap
/// away.
private struct GoalCard: View {
    let car: Car?
    let lp: Loadpoint?
    let home: HomeModels
    @Binding var editing: Bool
    @Binding var goalCarID: String?
    /// The whole card, or on a page that fits one screen its head (the
    /// state, the goal and Change) on the page and the rest (the bar, the
    /// cost and Only spare solar) behind More.
    var part: Part = .all
    /// Opens Charge now's sheet.
    var chargeNow: () -> Void = {}
    /// Opens More, from the head's foot.
    var more: (() -> Void)?
    @Environment(\.dynamicTypeSize) private var typeSize

    enum Part { case all, head, rest }

    private var head: Bool { part != .rest }
    private var rest: Bool { part != .head }

    /// The goal line 18 pt and its day 14 pt, growing with the text.
    @ScaledMetric(relativeTo: .title3) private var goalSize: CGFloat = 18
    @ScaledMetric(relativeTo: .subheadline) private var subSize: CGFloat = 14
    @Environment(\.tabShown) private var shown
    /// Behind, the card keeps what it read (`Kept`).
    @State private var kept = Kept<CarReading>()

    var body: some View {
        let model = home.loadpoints
        let cars = home.cars
        let site = home.site
        let zone = model.zone
        let car = goalCarID.flatMap { cars.car($0) } ?? self.car
        let lp = goalCarID != nil ? car.flatMap { cars.charger(of: $0) } : self.lp
        let canControl = car != nil ? cars.canControl : site.canConfigure
        let goal = car?.goal ?? (car == nil ? lp?.schedule.map { Self.goal($0, zone: zone) } : nil)
        let save = car.flatMap { cars.goalSave[$0.id] } ?? lp.flatMap { model.goalSave[$0.id] }
        // Whether the plan makes the goal, from the box's shortfall: when
        // it does not, the card says what it reaches instead (the drawing).
        let read = kept(shown) {
            CarReading(level: CarReading.level(car, lp, cars: cars, model: model),
                       readiness: lp.flatMap { $0.pluggedIn ? model.readiness($0) : nil })
        }
        let level = read.level
        let readiness = read.readiness
        let short = goal == nil ? nil : CarClockMiddle.short(readiness, zone: zone)
        VStack(alignment: .leading, spacing: goal == nil ? 10 : 14) {
            // "GOAL · WEEKLY SCHEDULE ACTIVE", the state in the sun's gold,
            // or "GOAL · ⚠ WON'T MAKE IT" in amber with Charge now beside it.
            if head {
            HStack(alignment: .center, spacing: 8) {
                (Text(C("GOAL") + " · ").foregroundStyle(Theme.ink2)
                    + Text(short != nil ? C("⚠ WON'T MAKE IT") : goal == nil ? C("NO GOAL") : (goal?.days == 0 ? C("ONE-OFF GOAL") : C("WEEKLY SCHEDULE ACTIVE")))
                    .foregroundStyle(short != nil ? Theme.amber : goal == nil ? Theme.ink2 : Theme.solar))
                    .font(Theme.mono(.caption2, weight: .medium))
                    .tracking(1.3)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                    .dynamicTypeSize(...DynamicTypeSize.accessibility1)
                Spacer(minLength: 8)
                if cars.keepsCars && cars.ordered.count > 1 {
                    carTabs(cars: cars, selected: car)
                }
                if short != nil, let lp, site.canConfigure, EVText.holdChoice(lp) != .chargeNow {
                    Button(action: chargeNow) {
                        Text(C("CHARGE NOW"))
                            .font(Theme.mono(.caption2, weight: .medium))
                            .tracking(1.2)
                            .foregroundStyle(Theme.amber)
                            .padding(.horizontal, 12)
                            .frame(minHeight: 32)
                            .background(Capsule().fill(Theme.amber.opacity(0.14)))
                            .overlay(Capsule().strokeBorder(Theme.amber.opacity(0.5), lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                    .disabled(!site.heardFromBox || model.holdSending(lp))
                    .padding(.vertical, -6)
                }
            }
            }
            if model.fromCache && car == nil, head {
                // The cache keeps no charger goal; say nothing rather than
                // "none".
                Text(EVText.suggestedGoalText())
                    .font(.title3.weight(.semibold))
                    .redacted(reason: .placeholder)
            } else if let goal {
                let s = CarsModel.schedule(goal, nowMs: site.minuteMs, zone: zone)
                let goalPct = CarText.goalPct(s)
                if head {
                Button { editing = true } label: {
                    // Side by side; at the accessibility sizes Change goes
                    // under the goal, so no word breaks.
                    let layout = typeSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 10)) : AnyLayout(HStackLayout(alignment: .center, spacing: 8))
                    layout {
                        VStack(alignment: .leading, spacing: 3) {
                            Text(short.map { CarWords.format("%1$@ by %2$@", AppWords.percent($0.reachPct), $0.at) } ?? GoalWeek.line(goal))
                                .font(.system(size: goalSize, weight: .semibold).monospacedDigit())
                                .foregroundStyle(Theme.ink)
                                .accessibilityIdentifier("car.goal")
                            Text(short != nil ? CarWords.format("goal %@ · too little time", goalPct.map(AppWords.percent) ?? "–")
                                 : GoalWeek.departure(goal, ms: EVText.nextDeadlineMs(s, nowMs: site.minuteMs, zone: zone), nowMs: site.minuteMs, zone: zone))
                                .font(.system(size: subSize))
                                .foregroundStyle(short != nil ? Theme.amber : Theme.solar)
                        }
                        if !typeSize.isAccessibilitySize { Spacer(minLength: 8) }
                        if canControl {
                            HStack(spacing: 6) {
                                Text(AppWords.text("Change"))
                                Image(systemName: "slider.horizontal.3")
                                    .font(.system(size: 13, weight: .semibold))
                            }
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(Theme.ink)
                            .padding(.horizontal, 16)
                            .frame(minHeight: 44)
                            .background(Capsule().fill(Theme.control))
                            .overlay(Capsule().strokeBorder(Theme.controlEdge, lineWidth: 1))
                        }
                    }
                    .fixedSize(horizontal: false, vertical: true)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .disabled(!canControl)
                .accessibilityHint(canControl ? C("Change the goal") : "")
                }
                if rest {
                CarLevelBar(
                    pct: level?.pct,
                    guessed: level?.guessed ?? true,
                    goalPct: goalPct,
                    setGoal: canControl && site.heardFromBox && goalPct != nil && (car.map { cars.dragsGoal($0) } ?? true) ? { newPct in
                        Task {
                            if let car {
                                await cars.setGoalTarget(car, pct: newPct)
                            } else if let lp {
                                await model.saveGoal(lp, socPct: newPct, clock: EVText.goalClock(s, at: Date(), zone: zone), recurring: s.recurring, days: s.days, zone: zone)
                            }
                        }
                    } : nil
                )
                if let total = lp.flatMap({ lp in model.clockCost(lp).flatMap { CarDial.cost(minor: $0.minor, wh: $0.wh, currency: home.nodes.planShare.entry.currency) } }) {
                    HStack {
                        Spacer(minLength: 0)
                        EstimatedTotal(total: total.total, detail: total.detail).fixedSize()
                    }
                }
                if car != nil, cars.fromCache, let at = cars.readAtMs {
                    Hint(AppWords.format("Last known %@.", AppWords.clock(at, zone: zone)), tone: Theme.ink2)
                }
                if site.canConfigure {
                    surplus(car: car, lp: lp)
                        .disabled(!site.heardFromBox)
                }
                }
            } else if head {
                HStack(alignment: .center, spacing: 10) {
                    Text(L("No goal yet. Without one, FTW only charges from spare solar."))
                        .font(.footnote)
                        .foregroundStyle(Theme.ink2)
                        .fixedSize(horizontal: false, vertical: true)
                    if canControl {
                        Spacer(minLength: 4)
                        Button { editing = true } label: {
                            Text(C("Create charging goal"))
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundStyle(Theme.ground)
                                .lineLimit(1)
                                .padding(.horizontal, 14)
                                .frame(minHeight: 36)
                                .background(Capsule().fill(Theme.ink))
                        }
                        .buttonStyle(.plain)
                        .fixedSize()
                        .disabled(!site.heardFromBox)
                    }
                }
            }
            if let save, !editing, head {
                Hint(LoadpointsModel.goalText(save), tone: { if case .failed = save { return Theme.alarm }; return Theme.ink2 }())
            }
            if let more {
                Divider().overlay(Theme.hairline).padding(.horizontal, -18)
                Button(action: more) {
                    HStack {
                        Text(C(goal == nil ? "Level" : "Level, cost and solar"))
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(Theme.ink)
                        Spacer(minLength: 8)
                        Image(systemName: "chevron.up")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(Theme.ink3)
                    }
                    .frame(minHeight: 28)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("car.more")
            }
        }
        .padding(.horizontal, 18)
        .padding(.vertical, goal == nil ? 12 : 16)
        .background(RoundedRectangle(cornerRadius: 22, style: .continuous).fill(Theme.raised))
        .overlay(RoundedRectangle(cornerRadius: 22, style: .continuous).strokeBorder(Theme.hairline, lineWidth: 1))
        .haptic(trigger: save) { _, save in save?.haptic }
    }

    /// The sentence under the bar, by what the charger is told to do
    /// (docs/05-laddning.md, "Förklaringsrad").
    static func note(goal: Car.Goal?, lp: Loadpoint?, goalPct: Double?) -> String {
        let plugged = lp?.pluggedIn ?? false
        let choice = lp.flatMap { EVText.holdChoice($0) }
        if plugged, choice == .pause { return C("Paused. FTW does not charge until you choose Plan or Charge now.") }
        if plugged, choice == .chargeNow {
            return CarWords.format("Charges at once, whatever the price, to %@.", goalPct.map { AppWords.percent($0) } ?? C("full"))
        }
        if let goal { return CarWords.format("FTW charges when the price is lowest and is done by %@.", HomeGlance.clock(goal.readyByMin)) }
        return C("With no goal, FTW charges only from spare solar.")
    }

    /// Car pills in the card's top right corner, matching NowPriceCard's tabs.
    private func carTabs(cars: CarsModel, selected: Car?) -> some View {
        HStack(spacing: 0) {
            ForEach(cars.ordered.prefix(2)) { item in
                let active = item.id == selected?.id
                Button {
                    guard !active else { return }
                    withAnimation(.timingCurve(0.22, 1, 0.36, 1, duration: 0.4)) {
                        goalCarID = item.id
                    }
                } label: {
                    Text(item.shownName)
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(active ? Theme.ink : Theme.ink2)
                        .lineLimit(1)
                        .padding(.horizontal, 11).padding(.vertical, 5)
                        .background {
                            if active {
                                Capsule().fill(Theme.ink.opacity(0.1))
                                    .overlay(Capsule().strokeBorder(Theme.hairline))
                            }
                        }
                        .frame(minWidth: 44, minHeight: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(active ? .isSelected : [])
            }
        }
        .padding(.vertical, -10)
    }

    @ViewBuilder private func surplus(car: Car?, lp: Loadpoint?) -> some View {
        let model = home.loadpoints
        let cars = home.cars
        if let car {
            SurplusSwitch(on: cars.surplusOnly(car), sending: cars.surplusSending(car), receipt: cars.receipt(surplus: car), outcome: cars.outcome(surplus: car)) { on in
                Task { await cars.setSurplusOnly(car, on) }
            }
        } else if let lp {
            SurplusSwitch(on: model.surplusOnly(lp), sending: model.surplusSending(lp), receipt: model.receipt(surplus: lp), outcome: model.outcome(surplus: lp)) { on in
                Task { await model.setSurplusOnly(lp, on) }
            }
        }
    }

    /// A charger's schedule as a goal, for the same words.
    static func goal(_ s: Loadpoint.Schedule, zone: TimeZone) -> Car.Goal {
        Car.Goal(targetPermille: Int((s.socPct * 10).rounded()), readyByMin: EVText.goalClock(s, at: Date(), zone: zone),
                 days: s.recurring ? (s.days & 0x7F == 0 ? Car.Goal.everyDay : s.days) : 0, finishAtLimit: s.finishAtVehicleLimit)
    }
}

/// The goal on a bar as HannesB drew it: the bar fills to the goal in the
/// sun's gold with a glow, a white tick stands where the level is now, and a
/// round knob sits on the goal. With no goal the bar fills to the level.
private struct CarLevelBar: View {
    let pct: Double?
    let guessed: Bool
    let goalPct: Double?
    var setGoal: ((Double) -> Void)?
    @State private var dragged: Double?
    @State private var saving: Double?

    private static let knob: CGFloat = 15

    var body: some View {
        let shownGoal = dragged ?? saving ?? goalPct
        GeometryReader { geo in
            let w = geo.size.width
            let fill = min(1, max(0, (shownGoal ?? pct ?? 0) / 100))
            ZStack(alignment: .leading) {
                Capsule().fill(Theme.raised)
                    .overlay(Capsule().strokeBorder(Theme.hairline, lineWidth: 1))
                    .frame(height: 8)
                if fill > 0 {
                    Capsule()
                        .fill(LinearGradient(colors: [Theme.solar.opacity(0.65), Theme.solar], startPoint: .leading, endPoint: .trailing))
                        .frame(width: max(8, w * fill), height: 8)
                        .shadow(color: Theme.solar.opacity(0.35), radius: 6)
                }
                if let pct {
                    Capsule().fill(guessed ? Theme.ink2 : Theme.ink)
                        .frame(width: 2, height: 16)
                        .offset(x: min(w - 2, max(0, w * min(1, pct / 100) - 1)))
                }
                if let shownGoal {
                    Circle().fill(Theme.ink)
                        .frame(width: Self.knob, height: Self.knob)
                        .background(Circle().fill(Theme.ground).padding(-2))
                        .shadow(color: Theme.solar.opacity(0.8), radius: 5)
                        .offset(x: min(w - Self.knob, max(0, w * min(1, shownGoal / 100) - Self.knob / 2)))
                }
            }
            .frame(height: 44, alignment: .leading)
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { value in
                        guard setGoal != nil, w > 0 else { return }
                        let raw = min(100, max(10, Double(value.location.x / w) * 100))
                        dragged = (raw / 5).rounded() * 5
                    }
                    .onEnded { _ in
                        guard let setGoal, let value = dragged else { dragged = nil; return }
                        dragged = nil
                        guard value != goalPct else { return }
                        saving = value
                        setGoal(value)
                    }
            )
        }
        .frame(height: 44)
        .padding(.vertical, -11)
        .onChange(of: goalPct) { _, _ in saving = nil }
        .haptic(.selection, trigger: dragged)
        .animation(Theme.spring, value: pct)
        .accessibilityElement()
        .accessibilityLabel(C("Charge level"))
        .accessibilityValue([pct.map(AppWords.percent), shownGoal.map { C("GOAL").lowercased() + " " + AppWords.percent($0) }].compactMap { $0 }.joined(separator: ", "))
        .accessibilityAdjustableAction { dir in
            guard let setGoal, let cur = shownGoal else { return }
            let next = min(100, max(10, ((cur + (dir == .increment ? 5 : -5)) / 5).rounded() * 5))
            guard next != cur else { return }
            saving = next
            setGoal(next)
        }
    }
}

/// What the plan expects the charge to cost, as the box counts it:
/// "ESTIMATED TOTAL", the sum and its basis, right-aligned.
private struct EstimatedTotal: View {
    let total: String
    let detail: String

    var body: some View {
        VStack(alignment: .trailing, spacing: 2) {
            Text(C("ESTIMATED TOTAL"))
                .font(.system(size: 10, design: .monospaced).weight(.medium))
                .tracking(1.2)
                .foregroundStyle(Theme.ink2)
                .lineLimit(1)
            Text(total)
                .font(.system(size: 18, weight: .semibold).monospacedDigit())
                .tracking(-0.4)
                .foregroundStyle(Theme.ink)
                .contentTransition(.numericText())
                .accessibilityIdentifier("car.cost")
            Text(detail)
                .font(.system(size: 11).monospacedDigit())
                .foregroundStyle(Theme.ink2)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Theme.raised))
        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(Theme.hairline, lineWidth: 1))
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
        .accessibilityElement(children: .combine)
    }
}

// MARK: The level by hand

/// "Set the level by hand", folded away while the car reports its own
/// level and open while the level is unknown: 20, 40, 60, 80 and a step of
/// five either way, each tap one command, with its receipt.
private struct ManualLevel: View {
    let car: Car?
    let lp: Loadpoint?
    let home: HomeModels
    @State private var open = false

    var body: some View {
        let model = home.loadpoints
        let cars = home.cars
        let canControl = car != nil ? cars.canControl : home.site.canConfigure
        let shown = open
        let receipt = car.flatMap { cars.receipt(level: $0) } ?? lp.flatMap { model.receipt(level: $0) }
        let outcome = car.flatMap { cars.outcome(level: $0) } ?? lp.flatMap { model.outcome(level: $0) }
        if canControl, car != nil || lp?.pluggedIn == true {
            VStack(alignment: .leading, spacing: 10) {
                Button {
                    withAnimation(Theme.spring) { open.toggle() }
                } label: {
                    HStack {
                        Text(C("Enter the level by hand"))
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundStyle(Theme.ink)
                        Spacer(minLength: 8)
                        Image(systemName: "chevron.down")
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(Theme.ink2)
                            .rotationEffect(.degrees(shown ? 180 : 0))
                    }
                    .frame(minHeight: 64)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("car.level.hand")
                if open {
                    LevelChips(current: current ?? EVText.assumedPct) { pct in
                        Task {
                            if let car { await cars.setLevel(car, pct: pct) } else if let lp { await model.setLevel(lp, pct: pct) }
                        }
                    }
                    .disabled(!home.site.heardFromBox)
                    .transition(.opacity)
                }
                if let receipt, let outcome {
                    CommandReceipt(receipt: receipt, text: outcome.text, tone: outcome.tone)
                        .transition(.opacity)
                }
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 0)
            .background(RoundedRectangle(cornerRadius: 22, style: .continuous).fill(Theme.raised))
            .overlay(RoundedRectangle(cornerRadius: 22, style: .continuous).strokeBorder(Theme.hairline, lineWidth: 1))
            .animation(Theme.spring, value: receipt)
            .haptic(.selection, trigger: current)
            .haptic(trigger: outcome?.tone) { _, tone in tone?.haptic }
        }
    }

    private var current: Double? {
        if let car { return home.cars.chosenLevel(car) ?? home.cars.level(car)?.pct }
        return lp.flatMap { home.loadpoints.chosenLevel($0) ?? home.loadpoints.level($0)?.pct }
    }
}

/// 20, 40, 60, 80 and a step of five either way. Each tap goes to the box
/// at once; there is no Save.
struct LevelChips: View {
    let current: Double
    let choose: (Double) -> Void
    @Environment(\.dynamicTypeSize) private var textSize

    var body: some View {
        VStack(spacing: 8) {
            // Four across, two at the accessibility sizes: a chip never wraps.
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: textSize.isAccessibilitySize ? 2 : 4), spacing: 8) {
                ForEach(EVText.levelPresets, id: \.self) { pct in
                    chip(AppWords.percent(pct), selected: current.rounded() == pct, label: AppWords.percent(pct)) { choose(pct) }
                }
            }
            // − 60 % +, as drawn: 48 pt buttons round the figure.
            HStack(spacing: 12) {
                let down = EVText.stepped(current, up: false)
                let up = EVText.stepped(current, up: true)
                step("−", label: AppWords.format("Set %@", AppWords.percent(down))) { choose(down) }
                Text(AppWords.percent(current.rounded()))
                    .font(.system(size: 20, weight: .semibold).monospacedDigit())
                    .tracking(-0.4)
                    .foregroundStyle(Theme.ink)
                    .frame(minWidth: 64)
                    .contentTransition(.numericText())
                step("+", label: AppWords.format("Set %@", AppWords.percent(up))) { choose(up) }
            }
        }
        .padding(.vertical, 4)
        .animation(Theme.spring, value: current)
    }

    private func step(_ symbol: String, label: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(symbol)
                .font(.system(size: 22, weight: .medium))
                .foregroundStyle(Theme.ink)
                .frame(maxWidth: .infinity, minHeight: 48)
                .background(Capsule().fill(Theme.control))
                .overlay(Capsule().strokeBorder(Theme.controlEdge, lineWidth: 1))
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }

    @ViewBuilder private func chip(_ text: String, selected: Bool, label: String, action: @escaping () -> Void) -> some View {
        let title = Text(text)
            .font(.body.weight(.semibold).monospacedDigit())
            .lineLimit(1)
            .minimumScaleFactor(0.6)
            .padding(.vertical, 4)
            .frame(maxWidth: .infinity)
        // The chosen one prominent, in ink; the others in plain glass.
        Group {
            if selected {
                Button(action: action) { title.foregroundStyle(Theme.ground) }
                    .buttonStyle(.glassProminent)
                    .tint(Theme.ink)
            } else {
                Button(action: action) { title.foregroundStyle(Theme.ink) }
                    .buttonStyle(.glass)
            }
        }
        .accessibilityLabel(label)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

/// Whether the car makes its goal, in the plan's own numbers.
struct Readiness: View {
    let readiness: EVText.Readiness
    let text: String

    var body: some View {
        Label {
            Text(text)
                .font(.subheadline.weight(.medium))
                .foregroundStyle(Theme.ink)
                .fixedSize(horizontal: false, vertical: true)
        } icon: {
            // A plan is not a confirmation: in ink when it makes it, alarm
            // when it does not.
            Image(systemName: short ? "exclamationmark.triangle.fill" : "checkmark.circle")
                .foregroundStyle(short ? Theme.alarm : Theme.ink2)
                .contentTransition(.symbolEffect(.replace))
        }
        .accessibilityElement(children: .combine)
    }

    private var short: Bool {
        if case .short = readiness { return true }
        return false
    }
}

// MARK: Plan, Charge now, Pause

/// Plan · Charge now · Pause, always in these places, as one segmented row
/// under the clock (HannesB's design). The one the box reports is chosen,
/// and none while it waits for the owner to choose; the one asked for
/// turns while it travels. A tap on Plan while the car is on its plan
/// opens the goal the plan works to. A tap on Charge now opens its sheet,
/// where Start stands; while it runs the sheet changes it. Where the page scrolls
/// the box's receipt stands under them; where it fits one screen the
/// clock or the chart shows it, over the bar, so the bar holds still.
struct ControlBar: View {
    let lp: Loadpoint
    let model: LoadpointsModel
    var editGoal: (() -> Void)?
    /// Opens Charge now's sheet.
    let chargeNow: () -> Void
    /// The receipt under the bar, or elsewhere on the page.
    var receiptUnder = true
    @Environment(\.dynamicTypeSize) private var typeSize

    typealias Choice = EVText.HoldChoice

    /// What the box reports the charger is doing.
    private var current: Choice? { EVText.holdChoice(lp) }

    /// The choice on its way to the box.
    private var asked: Choice? {
        guard let step = model.holdStep[lp.id], !step.settled else { return nil }
        switch step.ask {
        case .chargeNow: return .chargeNow
        case .pause: return .pause
        case .resume: return .plan
        case .level, .surplusOnly, .boost: return nil
        }
    }

    var body: some View {
        let current = self.current
        let asked = self.asked
        let shown = receiptUnder && HoldReceipt.shown(lp, model)
        VStack(alignment: .leading, spacing: 8) {
            // Side by side; at the accessibility sizes one under the other,
            // so no name is cut.
            let stacked = typeSize.isAccessibilitySize
            let layout = stacked ? AnyLayout(VStackLayout(spacing: 4)) : AnyLayout(HStackLayout(spacing: 4))
            layout {
                ForEach(Choice.allCases) { c in
                    segment(c, chosen: asked == nil && c == current, waiting: asked == c)
                }
            }
            .padding(4)
            .background(RoundedRectangle(cornerRadius: 24, style: .continuous).fill(Theme.raised))
            .overlay(RoundedRectangle(cornerRadius: 24, style: .continuous).strokeBorder(Theme.hairline, lineWidth: 1))
            // The box's receipt, under the bar while a command travels and
            // once it answers; the drawing has no line here otherwise.
            if shown {
                HoldReceipt(lp: lp, model: model)
            }
        }
        .animation(Theme.spring, value: shown)
        .animation(Theme.spring, value: current)
        // Commands answer once, when the box says what it did.
        .haptic(trigger: model.outcome(hold: lp)?.tone) { _, tone in tone?.haptic }
        // A row of controls: whole words before the largest letters.
        .dynamicTypeSize(...DynamicTypeSize.accessibility2)
    }

    private func segment(_ c: Choice, chosen: Bool, waiting: Bool) -> some View {
        Button {
            if chosen, c == .plan { editGoal?() }
            if c == .chargeNow { return chargeNow() }
            guard EVText.tapSends(c, lp), !model.holdSending(lp) else { return }
            Task {
                if c == .plan { await model.backToPlan(lp) } else { await model.pause(lp) }
            }
        } label: {
            // The drawing's segment: its name alone, the chosen one on a
            // raised pill with an edge; a dotted ring while one travels.
            HStack(spacing: 6) {
                if waiting {
                    Image(systemName: "circle.dotted")
                        .symbolEffect(.rotate, options: .repeating, isActive: true)
                }
                // One line in every state, so no segment is taller.
                Text(c.title)
                    .lineLimit(1)
                    .minimumScaleFactor(0.6)
            }
            .font(.system(size: 14, weight: .semibold))
            .foregroundStyle(chosen ? Theme.ink : Theme.ink2)
            .frame(maxWidth: .infinity, minHeight: 40)
            .background {
                if chosen {
                    Capsule().fill(Theme.control)
                        .overlay(Capsule().strokeBorder(Theme.controlEdge, lineWidth: 1))
                }
            }
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .disabled(waiting)
        .accessibilityAddTraits(chosen ? .isSelected : [])
        .accessibilityValue(waiting ? L("Sending to your box…") : "")
        .accessibilityHint(chosen && c == .plan && editGoal != nil ? C("Change the goal") : c == .chargeNow ? C("Speed, time and home battery") : "")
        .accessibilityIdentifier("car.control.\(c)")
    }
}

extension EVText.HoldChoice {
    var title: String {
        switch self {
        case .plan: return L("Plan")
        case .chargeNow: return L("Charge now")
        case .pause: return L("Pause")
        }
    }

    var symbol: String {
        switch self {
        case .plan: return "calendar.badge.clock"
        case .chargeNow: return "bolt.fill"
        case .pause: return "pause.fill"
        }
    }
}

/// The receipt log and one sentence under it: what the box did, or, in
/// alarm red, why not.
/// The box's receipt for Plan, Charge now or Pause, while a command
/// travels and for a while after the box answers; nothing otherwise.
struct HoldReceipt: View {
    let lp: Loadpoint
    let model: LoadpointsModel

    static func shown(_ lp: Loadpoint, _ model: LoadpointsModel) -> Bool {
        model.receipt(hold: lp) != nil && model.outcome(hold: lp) != nil
    }

    var body: some View {
        if let receipt = model.receipt(hold: lp), let outcome = model.outcome(hold: lp) {
            CommandReceipt(receipt: receipt, text: outcome.text, tone: outcome.tone)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 4)
                .transition(.opacity)
        }
    }
}

struct CommandReceipt: View {
    let receipt: ReceiptLog
    let text: String
    let tone: EVText.Outcome.Tone

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            ReceiptRow(receipt: receipt)
                .accessibilityIdentifier("car.receipt")
            Text(text)
                .font(.footnote.weight(.medium))
                .foregroundStyle(color)
                .contentTransition(.opacity)
                .fixedSize(horizontal: false, vertical: true)
                .animation(.easeInOut(duration: 0.2), value: text)
        }
        .accessibilityElement(children: .combine)
    }

    private var color: Color {
        switch tone {
        case .working: return Theme.ink2
        case .done: return Theme.live
        case .warning, .failed: return Theme.alarm
        }
    }
}

/// The room a receipt takes, its line and two lines of text, laid out as
/// `CommandReceipt` lays them out and left empty.
struct ReceiptSpace: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            ReceiptRow(receipt: ReceiptLog())
            Text(verbatim: "\n").font(.footnote.weight(.medium))
        }
        .hidden()
        .accessibilityHidden(true)
    }
}

// MARK: The demo's own cable

struct DemoBlock: View {
    let lp: Loadpoint
    let model: LoadpointsModel

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Kicker(L("Demo"))
            Button(L(lp.pluggedIn ? "Unplug the car" : "Plug in the car")) {
                SimulatedBox.current?.setCarPluggedIn(!lp.pluggedIn)
                model.reread()
            }
            .buttonStyle(.glass)
            Text(L("The demo plugs in a car FTW cannot read, so FTW assumes 20 %."))
                .font(.footnote)
                .foregroundStyle(Theme.ink3)
        }
    }
}

/// Before the first answer and with nothing cached: the shape of the
/// screen, not a spinner.
private struct Placeholder: View {
    var body: some View {
        VStack(alignment: .center, spacing: 24) {
            Circle()
                .stroke(Theme.ink3.opacity(0.3), lineWidth: 16)
                .frame(width: 260, height: 260)
            Text("80 % by 07:00 on weekdays").font(.headline)
        }
        .frame(maxWidth: .infinity)
        .foregroundStyle(Theme.ink3)
        .redacted(reason: .placeholder)
    }
}
