import FTWKit
import SwiftUI

/// Charge now in one place (xorath, 14 Dec 2026): its speed, for how long,
/// and whether the home battery helps, chosen before Start. There were two
/// "charge now", and the home battery's own started nothing. While Charge
/// now runs the same rows change it, each sent at once with its receipt,
/// and the button goes back to the plan. Only an owner's phone opens it,
/// with a car on the charger.
struct ChargeNowSheet: View {
    let lp: Loadpoint
    let model: LoadpointsModel
    /// Only spare solar as the goal's switch shows it: the battery waits
    /// while it is on.
    let surplusOnly: Bool
    /// The box reads a home battery.
    let hasBattery: Bool
    /// The box answers: without it nothing here can be sent.
    let reachable: Bool
    /// The clock the start's note counts from, by the minute.
    let nowMs: Double

    /// Where the finger left the slider, until the box has answered.
    @State private var held: Double?
    @State private var dragging = false
    /// The time and the battery's help for the next Start.
    @State private var durationS: Int?
    @State private var helps = false
    @State private var reservePct = ChargeText.reserveStart
    /// The sheet's height for its content, measured once laid out.
    @State private var fitted: CGFloat = 430
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var typeSize

    private var running: Bool { EVText.isHolding(lp) }
    private var sending: Bool { model.holdSending(lp) || model.boostSending(lp) }
    private var amps: Int { held.map { Int($0.rounded()) } ?? model.speed(lp) }
    private var blocked: Bool { ChargeText.batteryHint(lp, surplusOnly: surplusOnly)?.blocks == true }
    private var order: ChargeOrder {
        ChargeOrder(amps: amps, durationS: durationS, reservePct: hasBattery && helpsShown && !blocked ? reservePct : nil)
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    speed
                    if !ChargeText.times(lp).isEmpty { time }
                    if hasBattery { battery }
                    foot
                }
                .padding(.horizontal, 20)
                .padding(.top, 4)
                .padding(.bottom, 12)
                .frame(maxWidth: 640, alignment: .leading)
                .frame(maxWidth: .infinity)
                .disabled(!reachable)
            }
            .scrollBounceBehavior(.basedOnSize)
            .onScrollGeometryChange(for: CGFloat.self) { g in
                (g.contentSize.height + g.contentInsets.top + g.contentInsets.bottom).rounded()
            } action: { _, height in
                if height > 0, abs(height - fitted) > 1 { fitted = height }
            }
            .background(Theme.ground)
            .navigationTitle(L("Charge now"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(role: .close) { dismiss() }
                        .accessibilityIdentifier("charge.close")
                }
            }
        }
        .presentationDetents([.height(fitted)])
        .presentationDragIndicator(.visible)
        .presentationBackground(Theme.ground)
        .animation(Theme.spring, value: running)
        .animation(Theme.spring, value: helpsShown)
        // Nothing here means anything without a car on the charger.
        .onChange(of: lp.pluggedIn) { _, plugged in
            if !plugged { dismiss() }
        }
    }

    // MARK: Speed

    /// In amps, from the charger's floor to its ceiling. While Charge now
    /// runs, letting go sends the new speed as the same hold.
    private var speed: some View {
        let range = EVText.current(lp)
        return VStack(alignment: .leading, spacing: 6) {
            Text(ChargeText.speed(lp, amps: amps))
                .font(.title2.weight(.semibold).monospacedDigit())
                .foregroundStyle(Theme.ink)
                .contentTransition(.numericText(value: Double(amps)))
                .accessibilityHidden(true)
            Slider(
                value: Binding(get: { held ?? Double(model.speed(lp)) }, set: { value in
                    held = value
                    // VoiceOver steps it without a drag: each step is a let-go.
                    if !dragging { send(value) }
                }),
                in: Double(range.minA)...Double(range.maxA),
                step: 1
            ) {
                Text(ChargeWords.text("Charging speed"))
            } minimumValueLabel: {
                Text(verbatim: "\(range.minA)\u{00A0}A")
            } maximumValueLabel: {
                Text(verbatim: "\(range.maxA)\u{00A0}A")
            } onEditingChanged: { editing in
                dragging = editing
                if !editing, let held { send(held) }
            }
            .font(.footnote.monospacedDigit())
            .foregroundStyle(Theme.ink2)
            // Its ends stay small, so the track keeps its length; the figure
            // over it says the speed at full size.
            .dynamicTypeSize(...DynamicTypeSize.xxLarge)
            .tint(Theme.ink)
            .disabled(sending)
            .accessibilityValue(ChargeText.speed(lp, amps: amps))
            .accessibilityIdentifier("car.speed")
        }
        .haptic(.selection, trigger: amps)
    }

    private func send(_ value: Double) {
        let lp = lp
        Task {
            await model.setSpeed(lp, amps: Int(value.rounded()))
            held = nil
        }
    }

    // MARK: For how long

    private var time: some View {
        row(ChargeWords.text("For how long")) {
            Menu {
                Button(ChargeWords.text("Until I stop it")) { choose(nil) }
                ForEach(ChargeText.times(lp), id: \.self) { s in
                    Button(ChargeText.duration(s)) { choose(s) }
                }
            } label: {
                HStack(spacing: 5) {
                    Text(ChargeText.time(lp, chosen: durationS, zone: model.zone))
                        .contentTransition(.numericText())
                    Image(systemName: "chevron.up.chevron.down")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(Theme.ink3)
                }
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .disabled(sending)
            .accessibilityIdentifier("charge.time")
        }
    }

    /// Before Start a choice; while it runs the new time, sent at once.
    private func choose(_ s: Int?) {
        guard running else { durationS = s; return }
        let lp = lp
        Task { await model.setTime(lp, durationS: s) }
    }

    // MARK: The home battery

    /// On while the box lets it help, also when that began elsewhere.
    private var helpsShown: Bool { live ? lp.boostActive : helps }
    /// The switch acts on the box rather than on the next Start.
    private var live: Bool { running || lp.boostActive }

    private var battery: some View {
        let hint = ChargeText.batteryHint(lp, surplusOnly: surplusOnly)
        return VStack(alignment: .leading, spacing: 0) {
            Toggle(isOn: Binding(get: { helpsShown && !blocked }, set: help)) {
                Text(ChargeWords.text("Use the home battery"))
                    .font(.subheadline)
                    .foregroundStyle(Theme.ink2)
            }
            .toggleStyle(OnSwitch())
            .disabled(sending || blocked)
            .frame(minHeight: 44)
            .accessibilityIdentifier("car.battery")
            if let hint {
                Text(hint.text)
                    .font(.footnote)
                    .foregroundStyle(Theme.ink2)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if helpsShown, !blocked {
                row(ChargeWords.text(lp.boostActive ? "Keeps at least" : "Keep at least")) {
                    if lp.boostActive {
                        Text(AppWords.percent(lp.boostReservePct ?? Double(reservePct)))
                    } else {
                        HStack(spacing: 10) {
                            Text(AppWords.percent(Double(reservePct)))
                                .fixedSize()
                                .contentTransition(.numericText(value: Double(reservePct)))
                            ReserveSteps(pct: $reservePct)
                        }
                    }
                }
                .transition(.opacity)
            }
        }
    }

    private func help(_ on: Bool) {
        guard live else { helps = on; return }
        // Off here is off for the next Start too.
        helps = on
        let lp = lp, keep = on ? reservePct : nil
        Task { await model.setHelp(lp, reservePct: keep) }
    }

    // MARK: Start, and back

    private var foot: some View {
        VStack(alignment: .leading, spacing: 10) {
            ReceiptSlot(hint: note, receipt: said?.receipt, outcome: said?.outcome)
            // Asked again while the car draws nothing: the box takes the
            // same Charge now once more.
            if !running || EVText.tapSends(.chargeNow, lp) { start }
            if running { back }
        }
        .padding(.top, 2)
        .haptic(trigger: said?.outcome?.tone) { _, tone in tone?.haptic }
    }

    /// Before Start, what it will do; while it runs, what it does and when
    /// it ends.
    private var note: String {
        running ? ChargeText.runningNote(lp, zone: model.zone) : ChargeText.startNote(order, nowMs: nowMs, zone: model.zone)
    }

    /// The receipt of what was changed here: the charge's while it travels,
    /// else the battery's. Before Start only a battery stopped here has one.
    private var said: (receipt: ReceiptLog?, outcome: EVText.Outcome?)? {
        if running, model.holdSending(lp) || model.boostStep[lp.id] == nil { return (model.receipt(hold: lp), model.outcome(hold: lp)) }
        if model.boostStep[lp.id] != nil { return (model.receipt(boost: lp), model.outcome(boost: lp)) }
        return nil
    }

    private var start: some View {
        Button {
            let lp = lp, order = order, running = running
            Task {
                if running { await model.startAgain(lp) } else { await model.start(lp, order) }
            }
            dismiss()
        } label: {
            HStack(spacing: 8) {
                Image(systemName: "bolt.fill")
                Text(ChargeWords.text(running ? "Start again" : "Start"))
            }
            .font(.headline)
            .foregroundStyle(Theme.ground)
            .frame(maxWidth: .infinity, minHeight: 50)
            .background(Capsule().fill(Theme.ink))
        }
        .buttonStyle(.plain)
        .opacity(sending || !reachable ? 0.4 : 1)
        .disabled(sending)
        .accessibilityIdentifier("charge.start")
    }

    private var back: some View {
        Button {
            let lp = lp
            Task { await model.backToPlan(lp) }
            dismiss()
        } label: {
            Text(AppWords.text("Back to the plan"))
                .font(.headline)
                .foregroundStyle(Theme.ink)
                .frame(maxWidth: .infinity, minHeight: 50)
                .background(Capsule().fill(Theme.control))
                .overlay(Capsule().strokeBorder(Theme.controlEdge, lineWidth: 1))
        }
        .buttonStyle(.plain)
        .disabled(sending)
        .accessibilityIdentifier("charge.back")
    }

    /// A label and its value or control, the same height either way; at
    /// the accessibility sizes the label stands over it, so neither wraps.
    private func row<Content: View>(_ label: String, @ViewBuilder content: () -> Content) -> some View {
        let stacked = typeSize.isAccessibilitySize
        let layout = stacked ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(alignment: .center, spacing: 12))
        return layout {
            Text(label)
                .font(.subheadline)
                .foregroundStyle(Theme.ink2)
            if !stacked { Spacer(minLength: 8) }
            content()
                .font(.subheadline.weight(.semibold).monospacedDigit())
                .foregroundStyle(Theme.ink)
        }
        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
        .accessibilityElement(children: .contain)
    }
}
