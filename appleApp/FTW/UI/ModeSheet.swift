import FTWKit
import SwiftUI

/// How the home is run: the plan, with its planning style and whether the
/// battery may sell, or one of the manual modes. Each choice goes to the box
/// at once; there is no Save. A tap answers with a haptic, the row waits
/// with a turning mark while the box's mode keeps its tick, and the receipt
/// sits in a bar of fixed height at the foot, so no row moves under the
/// finger. A mode the box applied closes the sheet. The style is a scale
/// with five stops, sent when the finger lets go; the sheet stays, and says
/// what the new plan moved.
///
/// Under the modes, where the box plans for an empty house: Home or Away,
/// with a return time (srcfl/ftw-app#374). The box's choice keeps its tick
/// until the box answers, as a mode does; a viewer sees it and cannot
/// change it.
struct ModeSheet: View {
    let mode: ModeModel
    /// Home or Away, where the box offers the choice.
    var away: AwayModel?
    /// The plan, to say what a change of style moved.
    var plan: PlanShare?
    /// The change the sheet opened on, which is not its own to close for:
    /// a sheet opened again just after a mode was applied stays open.
    @State private var openedOn: ModeModel.Change?
    @Environment(\.dismiss) private var dismiss

    init(mode: ModeModel, away: AwayModel? = nil, plan: PlanShare? = nil) {
        self.mode = mode
        self.away = away
        self.plan = plan
        _openedOn = State(initialValue: mode.change)
    }
    /// The sheet's height for its content, measured once laid out.
    @State private var fitted: CGFloat = 520
    @State private var detent: PresentationDetent = .height(520)

    var body: some View {
        NavigationStack {
            List {
                planSection
                manualSection
                awaySection
            }
            .listStyle(.insetGrouped)
            .safeAreaBar(edge: .bottom) { ReceiptBar(mode: mode) }
            .scrollEdgeEffectStyle(.hard, for: .bottom)
            .onScrollGeometryChange(for: CGFloat.self) { g in
                (g.contentSize.height + g.contentInsets.top + g.contentInsets.bottom).rounded()
            } action: { _, height in
                fit(height)
            }
            .animation(Theme.spring, value: mode.pending)
            .animation(Theme.spring, value: mode.shown)
            .animation(Theme.spring, value: away?.isAway)
            .animation(Theme.spring, value: away?.pending)
            .navigationTitle(L("Mode"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(role: .close) { dismiss() }
                        .accessibilityIdentifier("mode.close")
                }
            }
        }
        .presentationDetents([.height(fitted), .large], selection: $detent)
        .presentationDragIndicator(.visible)
        // The haptic for the box's answer plays on Plan, which holds this
        // sheet, so it plays once with the sheet open or closed.
        .task(id: mode.change?.result) { await closeOnceApplied() }
        .onAppear {
            mode.activate()
            away?.activate()
        }
        .onDisappear {
            mode.deactivate()
            away?.deactivate()
        }
    }

    /// The sheet follows its content, unless the reader pulled it to full
    /// height.
    private func fit(_ height: CGFloat) {
        guard height > 0, abs(height - fitted) > 1 else { return }
        let following = detent != .large
        fitted = height
        if following { detent = .height(height) }
    }

    /// A mode the box applied: the tick has moved and the haptic said so;
    /// a moment later the sheet goes. A style or a sale stays, since the
    /// reader may change the other too.
    private func closeOnceApplied() async {
        guard let change = mode.change, change != openedOn, change.result == .applied, case .mode = change.ask else { return }
        try? await Task.sleep(for: .milliseconds(900))
        guard !Task.isCancelled else { return }
        dismiss()
    }

    /// Whether the plan runs, as the box has it until it answers, so the
    /// plan's settings and their footer hold still while a change waits.
    private var onPlan: Bool { ModeWords.isPlan(mode.pending == nil ? mode.shown : mode.actual) }

    /// The box's mode keeps its tick until the box answers; the row asked
    /// for waits beside it.
    private func ticked(_ isRow: (String?) -> Bool) -> Bool {
        mode.pending == nil ? isRow(mode.shown) : isRow(mode.actual)
    }

    @ViewBuilder private var planSection: some View {
        Section {
            choice(
                title: L("Plan"),
                help: ModeWords.help(mode.info(mode.prefs?.mappedMode ?? ModeModel.planFallback)),
                selected: ticked { ModeWords.isPlan($0) },
                waiting: mode.pending.map { ModeWords.isPlan($0) } ?? false,
                id: "plan"
            ) {
                await mode.usePlan()
            }
            // The plan's own settings stay in place whatever runs, so the
            // list never changes length under the finger. The scale rests
            // by itself while a manual mode runs.
            StyleScale(mode: mode, moved: plan?.moved)
                .padding(.vertical, 6)
            Toggle(L("Let the battery sell to the grid when it pays"), isOn: exportBinding)
                .disabled(!canSet || mode.prefs == nil || !onPlan)
                // On is a state: lime, where the ink tint would hide the knob.
                .tint(Theme.live)
        } header: {
            Text(L("How your home is run"))
        }
    }

    @ViewBuilder private var manualSection: some View {
        if !mode.manualModes.isEmpty {
            Section {
                ForEach(mode.manualModes) { m in
                    choice(
                        title: ModeWords.name(m),
                        help: ModeWords.help(m),
                        selected: ticked { $0 == m.key },
                        waiting: mode.pending == m.key,
                        id: m.key
                    ) {
                        await mode.set(m.key)
                    }
                }
            } header: {
                Text(L("Manual"))
            } footer: {
                Text(L("A manual mode runs until you choose another."))
            }
        }
    }

    /// Home or Away, where the box plans for an empty house. Away goes at
    /// once, with no end; the return time is set under it.
    @ViewBuilder private var awaySection: some View {
        if let away, away.offered {
            Section {
                choice(
                    title: AwayWords.text("Home"),
                    help: AwayWords.text("FTW plans for your usual use."),
                    selected: !away.isAway,
                    waiting: away.pending == .home,
                    id: "home",
                    enabled: away.canChange
                ) {
                    await away.set(.home)
                }
                choice(
                    title: AwayWords.text("Away"),
                    help: AwayWords.text("FTW plans for an empty house. Heating and car charging stay as they are."),
                    selected: away.isAway,
                    waiting: leaving(away),
                    id: "away",
                    enabled: away.canChange
                ) {
                    await away.set(.away(untilMs: nil))
                }
                if away.isAway {
                    AwayReturn(away: away)
                }
            } header: {
                Text(AwayWords.text("Home or away"))
            } footer: {
                Text(away.foot)
                    .foregroundStyle(away.problem == nil ? Theme.fgDim : Theme.alarm)
                    .accessibilityIdentifier("mode.away.foot")
            }
        }
    }

    /// Away was asked for from Home and is on its way.
    private func leaving(_ away: AwayModel) -> Bool {
        if case .away? = away.pending { return !away.isAway }
        return false
    }

    /// A change can go: the stream is up and nothing else is on its way.
    private var canSet: Bool { mode.connected && !mode.sending }

    private func choice(title: String, help: String, selected: Bool, waiting: Bool, id: String, enabled: Bool? = nil, _ run: @escaping () async -> Void) -> some View {
        let canSet = enabled ?? self.canSet
        return Button {
            guard !selected, canSet else { return }
            Task { await run() }
        } label: {
            HStack(alignment: .firstTextBaseline, spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.body.weight(.semibold)).foregroundStyle(Theme.fg)
                    if !help.isEmpty {
                        Text(help).font(.footnote).foregroundStyle(Theme.fgDim).fixedSize(horizontal: false, vertical: true)
                    }
                }
                Spacer(minLength: 8)
                Image(systemName: waiting ? "circle.dotted" : (selected ? "checkmark.circle.fill" : "circle"))
                    .foregroundStyle(selected || waiting ? Theme.accent : Theme.fgMuted)
                    .contentTransition(.symbolEffect(.replace))
                    .symbolEffect(.rotate, options: .repeating, isActive: waiting)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        // The running mode never greys out; the others rest while a change
        // is on its way or the box is out of reach, and the bar says why.
        .disabled(!selected && !waiting && !canSet)
        .accessibilityAddTraits(selected ? .isSelected : [])
        .accessibilityValue(waiting ? L("Sending to your box…") : "")
        .accessibilityIdentifier("mode.choice.\(id)")
    }

    private var exportBinding: Binding<Bool> {
        Binding(
            get: { mode.shownExport ?? false },
            set: { on in
                Task { await mode.setExport(on) }
            }
        )
    }
}

/// The return time under Away: a switch for a set time, and the time, in
/// the household's own zone. A time goes to the box once it has rested a
/// moment, so the wheels do not send every step, and what the box answers
/// is what stays.
private struct AwayReturn: View {
    let away: AwayModel
    /// The time under the finger, until the box has answered.
    @State private var draftMs: Double?

    /// How long a time rests before it goes.
    private static let restMs = 1_200

    var body: some View {
        Toggle(AwayWords.text("Back at a set time"), isOn: timed)
            .disabled(!away.canChange)
            // On is a state: lime, where the ink tint would hide the knob.
            .tint(Theme.live)
            .accessibilityIdentifier("mode.away.timed")
        if let shown = draftMs ?? away.shownUntilMs {
            DatePicker(AwayWords.text("Back"), selection: time(shown), in: range, displayedComponents: [.date, .hourAndMinute])
                .environment(\.timeZone, away.zone)
                .disabled(!away.reachable)
                .accessibilityIdentifier("mode.away.until")
                .task(id: draftMs) { await sendOnceRested() }
        }
    }

    private var range: ClosedRange<Date> {
        let now = away.nowMs
        return Date(timeIntervalSince1970: (now + AwayModel.soonestMs) / 1000)...Date(timeIntervalSince1970: (now + AwayModel.longestMs) / 1000)
    }

    /// On asks for this hour tomorrow, which the owner then moves; off
    /// asks for Away with no end.
    private var timed: Binding<Bool> {
        Binding(
            get: { (draftMs ?? away.shownUntilMs) != nil },
            set: { on in
                draftMs = nil
                Task { await away.set(.away(untilMs: on ? AwayModel.suggestedUntilMs(nowMs: away.nowMs) : nil)) }
            }
        )
    }

    private func time(_ shown: Double) -> Binding<Date> {
        Binding(
            get: { Date(timeIntervalSince1970: shown / 1000) },
            set: { draftMs = ($0.timeIntervalSince1970 * 1000).rounded() }
        )
    }

    /// The time under the finger has rested: it goes, after any change
    /// still on its way, and the picker shows what the box holds.
    private func sendOnceRested() async {
        guard let draft = draftMs else { return }
        try? await Task.sleep(for: .milliseconds(Self.restMs))
        while away.pending != nil, !Task.isCancelled {
            try? await Task.sleep(for: .milliseconds(100))
        }
        guard !Task.isCancelled else { return }
        if draft != away.untilMs { await away.set(.away(untilMs: draft)) }
        if draftMs == draft { draftMs = nil }
    }
}

/// The foot of the sheet: why the choices rest, or the receipt of the
/// last change. Its height is held for the longest receipt, so nothing
/// above it moves when one arrives.
private struct ReceiptBar: View {
    let mode: ModeModel

    var body: some View {
        ZStack(alignment: .topLeading) {
            // The room a receipt needs, at any text size.
            ReceiptRoom()
            content
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 10)
        .animation(Theme.spring, value: mode.outcome)
        .animation(Theme.spring, value: mode.connected)
        .accessibilityIdentifier("mode.receipt")
        // A bar at the foot of the sheet: it must leave the choices room at
        // the largest text, so it stops growing before them.
        .dynamicTypeSize(...DynamicTypeSize.xxLarge)
    }

    @ViewBuilder private var content: some View {
        if let outcome = mode.outcome {
            ReceiptView(outcome: outcome)
                .transition(.opacity)
        } else if !mode.connected {
            Label(L("Waiting for your box. You can choose when it answers."), systemImage: "wifi.exclamationmark")
                .font(.footnote.weight(.medium))
                .foregroundStyle(Theme.fgDim)
                .transition(.opacity)
        }
    }
}
