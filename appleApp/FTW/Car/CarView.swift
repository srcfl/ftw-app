import FTWDemo
import FTWKit
import SwiftUI

/// The car, in the node view's material. On a box that keeps cars, the car
/// comes first: its name and level in large type with where the level
/// comes from and how old it is, its limit, then the charger in one line
/// while the car is on it, the goal, the plan and the level. On a box
/// without cars, or for a plug-in the box cannot name, the charger's power
/// is the hero, with the level beside it, as before. The goal comes before
/// the plan, on the first screen, and a tap on the ring or on Plan opens
/// it. Plan, Charge now and Pause sit in a glass bar at the foot, where
/// the thumb is and in the same places whatever the car does, with the
/// receipt log under them: SENT ▸ ACCEPTED ▸ MEASURED ▸ CONFIRMED, each
/// slot lit on its own evidence. The screen shows intent at once and a
/// result only once the box has confirmed it. On an owner's phone "Only
/// spare solar" stands with the goal, and the page ends, just over the bar,
/// with Charge now's speed and the home battery's help (`ChargeControls`).
struct CarView: View {
    let app: AppModel
    let home: HomeModels
    let id: String?
    @State private var editingGoal = false
    /// A car picked by its name over the ring, also one that is away, so
    /// every car's goal is a tap away.
    @State private var picked: String?
    /// The plan pans, reads or zooms: the page holds still.
    @State private var chartHolds = false
    @State private var chartTouch = DialTouch()
    @State private var scrub = ScrubModel()
    @State private var text = PeriodText()

    private var model: LoadpointsModel { home.loadpoints }
    private var cars: CarsModel { home.cars }

    /// On a box that keeps cars, the car this view is about: the one named,
    /// the one on the charger named, or the first, unless a charger asks
    /// which car is on it. Nil for a plug-in the box cannot name.
    private var car: Car? {
        guard cars.keepsCars else { return nil }
        if let c = cars.car(picked) { return c }
        if let c = cars.car(id) { return c }
        if let id, let lp = model.points.first(where: { $0.id == id }) { return cars.car(on: lp) }
        guard id == nil, cars.asking.isEmpty else { return nil }
        return cars.ordered.first
    }

    /// The charger: the car's while it is on one; else the one named or the
    /// first, as before cars.
    private var lp: Loadpoint? {
        if let car { return cars.charger(of: car) }
        if cars.keepsCars, id == nil, let asking = cars.asking.first { return asking }
        return id.flatMap { want in model.points.first { $0.id == want } } ?? model.points.first
    }

    /// Whoever may change the goal: the car's, or the charger's schedule.
    private var canEditGoal: Bool { car != nil ? cars.canControl : home.site.canConfigure }

    var body: some View {
        let car = self.car
        let lp = self.lp
        let editGoal: (() -> Void)? = canEditGoal ? { editingGoal = true } : nil
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                if let lp, cars.keepsCars, lp.chargerCar?.asking == true {
                    WhichCar(lp: lp, cars: cars, canChoose: cars.canControl)
                        .padding(.horizontal, 20)
                        .padding(.bottom, 28)
                }
                if let car {
                    CarHero(car: car, cars: cars, site: home.site, zone: model.zone, editGoal: editGoal) { id in
                        withAnimation(Theme.spring) { picked = id }
                    }
                        .padding(.horizontal, 20)
                    // What the car does now, and when it is ready or why not.
                    ChargerLine(car: car, lp: lp, model: model, cars: cars, site: home.site)
                        .padding(.horizontal, 20)
                        .padding(.top, 20)
                    CarGoalBlock(car: car, lp: lp, cars: cars, model: model, site: home.site, editing: $editingGoal)
                        .padding(.horizontal, 20)
                        .padding(.top, 28)
                    if let lp {
                        CarPlan(lp: lp, model: model, home: home, scrub: scrub, text: text)
                            .padding(.top, 28)
                    }
                    CarLevelBlock(car: car, cars: cars, canControl: cars.canControl)
                        .padding(.horizontal, 20)
                        .padding(.top, 28)
                    if let lp, lp.pluggedIn, home.site.canConfigure {
                        ChargeControls(lp: lp, model: model, surplusOnly: cars.surplusOnly(car), hasBattery: home.site.socPercent != nil, nowMs: home.site.minuteMs)
                            .disabled(!home.site.heardFromBox)
                            .padding(.horizontal, 20)
                            .padding(.top, 28)
                    }
                    if app.isDemo, let demo = lp ?? model.points.first {
                        DemoBlock(lp: demo, model: model)
                            .padding(.horizontal, 20)
                            .padding(.top, 28)
                    }
                } else if let lp {
                    if cars.keepsCars, cars.unnamed(lp), lp.chargerCar?.asking != true {
                        VisitorLine()
                            .padding(.horizontal, 20)
                            .padding(.bottom, 20)
                    }
                    // The hours ahead are a plan, not a reading: a finger on
                    // the plan leaves the hero on now.
                    NodeHero(site: home.site, node: .car, home: home, scrub: scrub, text: text, followsChart: false)
                        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
                        .padding(.horizontal, 20)
                    // The status line under the title is the only one.
                    StatusLines(lp: lp, model: model, site: home.site)
                        .padding(.horizontal, 20)
                        .padding(.top, 16)
                    // The goal and the level are drawn from what the last
                    // launch kept; inert until the box has spoken in this
                    // session.
                    GoalBlock(lp: lp, model: model, site: home.site, canControl: home.site.canConfigure, editing: $editingGoal)
                        .disabled(!home.site.heardFromBox)
                        .padding(.horizontal, 20)
                        .padding(.top, 28)
                    CarPlan(lp: lp, model: model, home: home, scrub: scrub, text: text)
                        .padding(.top, 28)
                    LevelBlock(lp: lp, model: model, canControl: home.site.canConfigure)
                        .disabled(!home.site.heardFromBox)
                        .padding(.horizontal, 20)
                        .padding(.top, 28)
                    if lp.pluggedIn, home.site.canConfigure {
                        ChargeControls(lp: lp, model: model, surplusOnly: model.surplusOnly(lp), hasBattery: home.site.socPercent != nil, nowMs: home.site.minuteMs)
                            .disabled(!home.site.heardFromBox)
                            .padding(.horizontal, 20)
                            .padding(.top, 28)
                    }
                    if app.isDemo {
                        DemoBlock(lp: lp, model: model)
                            .padding(.horizontal, 20)
                            .padding(.top, 28)
                    }
                } else if model.loaded {
                    Text(L("This box has no charger."))
                        .foregroundStyle(Theme.ink2)
                        .padding(20)
                } else {
                    Placeholder()
                        .padding(.horizontal, 20)
                }
            }
            .padding(.top, 8)
            .padding(.bottom, 24)
            .frame(maxWidth: 640, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .scrollDisabled(chartHolds)
        // Every touch, beside the scroll, for the plan: a gesture on the
        // plan itself stops the page scrolling.
        .simultaneousGesture(
            DragGesture(minimumDistance: 0, coordinateSpace: .global)
                .onChanged { chartTouch.change($0) }
                .onEnded { _ in chartTouch.end() }
        )
        .environment(\.chartPage, ChartPage(holds: $chartHolds, touch: chartTouch))
        .background(Theme.ground)
        .safeAreaBar(edge: .bottom) {
            if let lp, lp.pluggedIn, home.site.canConfigure {
                ControlBar(lp: lp, model: model, editGoal: editGoal)
                    .disabled(!home.site.heardFromBox)
            }
        }
        .scrollEdgeEffectStyle(.hard, for: .bottom)
        .animation(Theme.spring, value: model.points)
        .animation(Theme.spring, value: cars.cars)
        .navigationTitle(L("Car"))
        .navigationBarTitleDisplayMode(.inline)
        .refreshable {
            try? await model.loadChargers()
            if cars.keepsCars { try? await cars.load() }
        }
        .onAppear {
            model.activate()
            cars.activate()
            home.nodes.carEnergy.activate()
            model.watchPlan()
            home.prices.activate()
            LaunchClock.mark("first content")
        }
        .onDisappear {
            model.unwatchPlan()
            model.deactivate()
            cars.deactivate()
            home.nodes.carEnergy.deactivate()
            home.prices.deactivate()
        }
        .sheet(isPresented: $editingGoal) {
            if let car {
                GoalEditor(cars: cars, car: car, zone: model.zone)
            } else if let lp {
                GoalEditor(model: model, lp: lp)
            }
        }
    }
}

// MARK: What it does now

/// Under the hero: what the charger does in words, this plug-in's energy,
/// and when the box last said so once that is old.
struct StatusLines: View {
    let lp: Loadpoint
    let model: LoadpointsModel
    let site: SiteModel

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(EVText.status(lp, zone: model.zone))
                .font(.subheadline.weight(.medium))
                .foregroundStyle(Theme.ink)
                .contentTransition(.opacity)
                .fixedSize(horizontal: false, vertical: true)
            if let session = EVText.session(lp) {
                Text(session)
                    .font(.subheadline)
                    .foregroundStyle(Theme.ink2)
                    .contentTransition(.numericText())
            }
            if let note {
                Text(note.text)
                    .font(.footnote)
                    .foregroundStyle(note.warn ? Theme.alarm : Theme.ink2)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .accessibilityElement(children: .combine)
    }

    /// When the box said it: plainly when out of date, quietly when it is
    /// only a while ago. The chargers are not read on a timer.
    private var note: (text: String, warn: Bool)? {
        guard let at = model.readAtMs else { return model.stale ? (L("Waiting for your box."), true) : nil }
        if model.stale { return (model.error ?? AppWords.format("Last known %@.", AppWords.clock(at, zone: model.zone)), true) }
        if site.minuteMs - at > 60_000 { return (AppWords.format("Read at %@", AppWords.clock(at, zone: model.zone)), false) }
        return nil
    }
}

// MARK: The plan

/// The car on the same timeline as its node: what it charged, from the
/// box's hourly ledger, the live charge at now, and the plan's charging
/// after it as ghost bars. It opens on the six hours behind and the
/// eighteen ahead, following now, since the night's charge is what the
/// car view is for; drag, pinch and hold read across all three. Under it,
/// the plan in one sentence.
struct CarPlan: View {
    let lp: Loadpoint
    let model: LoadpointsModel
    let home: HomeModels
    let scrub: ScrubModel
    let text: PeriodText
    @State private var window = CarPlan.opening(nowMs: Date().timeIntervalSince1970 * 1000)
    @Environment(\.dynamicTypeSize) private var typeSize

    static func opening(nowMs: Double) -> TimelineWindow {
        TimelineWindow(nowMs: nowMs, spanMs: 24 * 3_600_000, nowAt: 0.25)
    }

    /// The window as the view opened, following now.
    private var atOpening: Bool { window.nowFraction == 0.25 && window.spanMs == 24 * 3_600_000 }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(alignment: .firstTextBaseline) {
                Kicker(TimelineLabel.window(window.following(nowMs: home.site.nowMs, clock: .of(.current)), nowMs: home.site.minuteMs, clock: .of(.current)))
                Spacer(minLength: 8)
                if !atOpening {
                    Button {
                        withAnimation(Theme.spring) { window = Self.opening(nowMs: home.site.nowMs) }
                    } label: {
                        Label(L("Now"), systemImage: "arrow.uturn.backward")
                    }
                    .font(.footnote.weight(.semibold))
                    .buttonStyle(.quiet)
                    .accessibilityIdentifier("car.timeline.today")
                }
            }
            .padding(.horizontal, 20)
            TimelineChartArea(site: home.site, node: .car, home: home, scrub: scrub, window: $window, series: [.car], text: text)
                .dynamicTypeSize(...DynamicTypeSize.xxLarge)
                .frame(height: 190)
                .padding(.horizontal, 4)
            ZStack(alignment: .topLeading) {
                Text(verbatim: "\n")
                Text(line).accessibilityIdentifier("car.plan.line")
            }
            .font(.subheadline)
            .foregroundStyle(Theme.ink2)
            .lineLimit(typeSize.isAccessibilitySize ? 5 : 2, reservesSpace: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            .transaction { $0.animation = nil }
            .padding(.horizontal, 20)
        }
    }

    private var line: String {
        PlanText.car(model.windows[lp.id] ?? lp.planWindows, nowMs: home.site.minuteMs, zone: model.zone)
    }
}

// MARK: How full is it?

/// How full the car is, told by tap. The level itself is the hero's; here
/// is where it comes from, the chips that tell FTW, and the level's
/// receipt.
struct LevelBlock: View {
    let lp: Loadpoint
    let model: LoadpointsModel
    let canControl: Bool
    @State private var correcting = false

    var body: some View {
        let level = model.level(lp)
        let assumed = level?.origin == .assumed || level?.origin == .unconfirmed
        VStack(alignment: .leading, spacing: 10) {
            Kicker(L("How full is the car?"))
            if let level {
                // The hero says FTW assumes; the line says what to do.
                Text(level.origin == .assumed && canControl ? L("Nobody has told FTW the car's level yet. Choose it below.") : EVText.origin(level, zone: model.zone))
                    .font(.subheadline)
                    .foregroundStyle(assumed ? Theme.ink : Theme.ink2)
                    .fixedSize(horizontal: false, vertical: true)
                if canControl {
                    if level.origin == .car, !correcting {
                        Button(L("Correct the level")) {
                            withAnimation(Theme.spring) { correcting = true }
                        }
                        .buttonStyle(.glass)
                    } else {
                        LevelChips(current: model.chosenLevel(lp) ?? level.pct) { pct in
                            Task { await model.setLevel(lp, pct: pct) }
                        }
                    }
                }
            } else if !lp.pluggedIn {
                Text(L("Plug in the car to tell FTW its level."))
                    .font(.subheadline)
                    .foregroundStyle(Theme.ink)
            } else {
                Text(L("Level unknown")).font(.headline).foregroundStyle(Theme.ink)
            }
            if let receipt = model.receipt(level: lp), let outcome = model.outcome(level: lp) {
                CommandReceipt(receipt: receipt, text: outcome.text, tone: outcome.tone)
                    .transition(.opacity)
            }
            if level?.origin == .car, !correcting, canControl {
                Text(L("Only correct it if the car shows something else."))
                    .font(.footnote)
                    .foregroundStyle(Theme.ink3)
            }
        }
        .animation(Theme.spring, value: model.receipt(level: lp))
        .sensoryFeedback(.selection, trigger: model.chosenLevel(lp))
        .sensoryFeedback(trigger: model.outcome(level: lp)?.tone) { _, tone in Self.feedback(tone) }
    }

    static func feedback(_ tone: EVText.Outcome.Tone?) -> SensoryFeedback? {
        switch tone {
        case .done?: return .success
        case .warning?: return .warning
        case .failed?: return .error
        default: return nil
        }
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
            HStack(spacing: 8) {
                let down = EVText.stepped(current, up: false)
                let up = EVText.stepped(current, up: true)
                chip("−5", selected: false, label: AppWords.format("Set %@", AppWords.percent(down))) { choose(down) }
                chip("+5", selected: false, label: AppWords.format("Set %@", AppWords.percent(up))) { choose(up) }
            }
        }
        .padding(.vertical, 4)
        .animation(Theme.spring, value: current)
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

// MARK: The goal

private struct GoalBlock: View {
    let lp: Loadpoint
    let model: LoadpointsModel
    let site: SiteModel
    let canControl: Bool
    @Binding var editing: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Kicker(L("Goal"))
            if model.fromCache {
                // The cache keeps no goal; say nothing rather than "none".
                Text(EVText.suggestedGoalText())
                    .font(.headline)
                    .redacted(reason: .placeholder)
            } else if let s = lp.schedule {
                Text(EVText.goal(s, at: Date(timeIntervalSince1970: site.minuteMs / 1000), zone: model.zone))
                    .font(.headline)
                    .foregroundStyle(Theme.ink)
                    .fixedSize(horizontal: false, vertical: true)
                if let next = EVText.nextGoal(lp, nowMs: site.minuteMs, zone: model.zone) {
                    Hint(next, tone: Theme.ink2)
                }
                if lp.pluggedIn, let r = model.readiness(lp) {
                    Readiness(readiness: r, text: EVText.readiness(r, level: model.level(lp), nowMs: site.minuteMs, zone: model.zone))
                }
                if canControl {
                    Button(L("Change")) { editing = true }
                        .buttonStyle(.glass)
                    SurplusSwitch(on: model.surplusOnly(lp), sending: model.surplusSending(lp), receipt: model.receipt(surplus: lp), outcome: model.outcome(surplus: lp)) { on in
                        Task { await model.setSurplusOnly(lp, on) }
                    }
                    .padding(.top, 8)
                }
            } else {
                Text(L("No goal yet. Without one, FTW only charges from spare solar."))
                    .font(.subheadline)
                    .foregroundStyle(Theme.ink)
                    .fixedSize(horizontal: false, vertical: true)
                if canControl {
                    HStack(spacing: 8) {
                        Button {
                            let g = EVText.suggestedGoal
                            Task { await model.saveGoal(lp, socPct: g.socPct, clock: g.clock, recurring: true, days: g.days, zone: model.zone) }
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
            if let save = model.goalSave[lp.id], !editing {
                Hint(LoadpointsModel.goalText(save), tone: { if case .failed = save { return Theme.alarm }; return Theme.ink2 }())
            }
        }
        .sensoryFeedback(trigger: model.goalSave[lp.id]) { _, save in
            switch save {
            case .saved?, .removed?: return .success
            case .failed?: return .error
            default: return nil
            }
        }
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

// MARK: Charge now, Pause, Back to the plan

/// Plan · Charge now · Pause, always in these places, in one glass group.
/// The one the box reports is chosen, and none while it waits for the owner
/// to choose; the one asked for turns while it travels. A tap on Plan while
/// the car is on its plan opens the goal the plan works to. A tap on Charge
/// now while the car draws nothing asks again (`EVText.tapSends`). Under
/// them the receipt log has room of its own, reserved, so nothing moves when
/// it arrives.
struct ControlBar: View {
    let lp: Loadpoint
    let model: LoadpointsModel
    var editGoal: (() -> Void)?
    @Environment(\.dynamicTypeSize) private var typeSize
    /// A low window, as the iPhone app gets on an iPad on its side: each
    /// button is one line, its icon beside its name, so the bar leaves the
    /// car in view.
    @Environment(\.verticalSizeClass) private var verticalSize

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
        let receipt = model.receipt(hold: lp)
        let outcome = model.outcome(hold: lp)
        let shown = receipt != nil && outcome != nil
        VStack(alignment: .leading, spacing: 10) {
            // Side by side; at the accessibility sizes one under the other,
            // so no name is cut.
            let stacked = typeSize.isAccessibilitySize
            let layout = stacked ? AnyLayout(VStackLayout(spacing: 6)) : AnyLayout(HStackLayout(spacing: 8))
            GlassEffectContainer(spacing: 8) {
                layout {
                    ForEach(Choice.allCases) { c in
                        button(c, chosen: asked == nil && c == current, waiting: asked == c, stacked: stacked)
                    }
                }
            }
            // Both stay in place and only fade, so a receipt that changes
            // four times in a few seconds never leaves a half-removed hint
            // behind it.
            ZStack(alignment: .topLeading) {
                ReceiptSpace()
                Text(L("Charge now runs until you go back to the plan or unplug."))
                    .font(.footnote)
                    .foregroundStyle(Theme.ink2)
                    .fixedSize(horizontal: false, vertical: true)
                    .opacity(shown ? 0 : 1)
                    .accessibilityHidden(shown)
                CommandReceipt(receipt: receipt ?? ReceiptLog(), text: outcome?.text ?? " ", tone: outcome?.tone ?? .working)
                    .opacity(shown ? 1 : 0)
                    .accessibilityHidden(!shown)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 4)
            .animation(Theme.spring, value: shown)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .animation(Theme.spring, value: current)
        // Commands answer once, when the box says what it did.
        .sensoryFeedback(trigger: model.outcome(hold: lp)?.tone) { _, tone in LevelBlock.feedback(tone) }
        // A bar of controls: whole words before the largest letters.
        .dynamicTypeSize(...DynamicTypeSize.accessibility2)
    }

    @ViewBuilder private func button(_ c: Choice, chosen: Bool, waiting: Bool, stacked: Bool) -> some View {
        // The chosen one prominent, in ink; the others in plain glass.
        if chosen {
            plain(c, chosen: true, waiting: waiting, stacked: stacked)
                .buttonStyle(.glassProminent)
                .tint(Theme.ink)
        } else {
            plain(c, chosen: false, waiting: waiting, stacked: stacked)
                .buttonStyle(.glass)
        }
    }

    private func plain(_ c: Choice, chosen: Bool, waiting: Bool, stacked: Bool) -> some View {
        Button {
            if chosen, c == .plan { editGoal?() }
            guard EVText.tapSends(c, lp), !model.holdSending(lp) else { return }
            Task {
                switch c {
                case .plan: await model.backToPlan(lp)
                case .chargeNow: await model.chargeNow(lp)
                case .pause: await model.pause(lp)
                }
            }
        } label: {
            let layout = stacked || verticalSize == .compact ? AnyLayout(HStackLayout(spacing: 10)) : AnyLayout(VStackLayout(spacing: 4))
            layout {
                Image(systemName: waiting ? "circle.dotted" : c.symbol)
                    .symbolEffect(.rotate, options: .repeating, isActive: waiting)
                    .contentTransition(.symbolEffect(.replace))
                // One line in every state, so the chosen button, with its
                // wider padding, is no taller than the others.
                Text(c.title)
                    .lineLimit(1)
                    .minimumScaleFactor(0.6)
            }
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(chosen ? Theme.ground : Theme.ink)
            .frame(maxWidth: .infinity, minHeight: 44)
            .padding(.vertical, 4)
        }
        .disabled(waiting)
        .accessibilityAddTraits(chosen ? .isSelected : [])
        .accessibilityValue(waiting ? L("Sending to your box…") : "")
        .accessibilityHint(chosen && c == .plan && editGoal != nil ? C("Change the goal") : "")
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
        VStack(alignment: .leading, spacing: 24) {
            Text("0,0 kW").font(Theme.figure(60))
            Text("Plugged in · charges at 01:00").font(.subheadline)
            Text("80 % by 07:00 on weekdays").font(.headline)
        }
        .foregroundStyle(Theme.ink3)
        .redacted(reason: .placeholder)
    }
}
