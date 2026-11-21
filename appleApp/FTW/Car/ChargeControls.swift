import FTWKit
import SwiftUI

// The car view's three charging controls beside the bar, which a tester
// found only on the box's own page (xorath, 14 Nov 2026). "Only spare
// solar" stands with the goal; the speed Charge now runs at and the home
// battery's help close the page, just over the bar. Only an owner's phone
// shows them, and each is one command with its receipt, as the bar's are.

/// Charge now's speed and the home battery's help, while the car is on a
/// charger, as the bar is.
struct ChargeControls: View {
    let lp: Loadpoint
    let model: LoadpointsModel
    /// Only spare solar as the goal's switch shows it: the battery waits
    /// while it is on.
    let surplusOnly: Bool
    /// The box reads a home battery.
    let hasBattery: Bool
    /// The clock the battery's time left counts by, by the minute.
    let nowMs: Double

    var body: some View {
        VStack(alignment: .leading, spacing: 28) {
            SpeedBlock(lp: lp, model: model)
            if hasBattery {
                BatteryBlock(lp: lp, model: model, surplusOnly: surplusOnly, nowMs: nowMs)
            }
        }
    }
}

/// "Only spare solar", with the goal: the car charges only from solar the
/// home does not use. One switch, one command; the line under it gives way
/// to the receipt in room of its own.
struct SurplusSwitch: View {
    let on: Bool
    let sending: Bool
    let receipt: ReceiptLog?
    let outcome: EVText.Outcome?
    let set: (Bool) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Toggle(isOn: Binding(get: { on }, set: set)) {
                Text(ChargeWords.text("Only spare solar"))
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(Theme.ink)
            }
            .toggleStyle(OnSwitch())
            .disabled(sending)
            .frame(minHeight: 44)
            .accessibilityIdentifier("car.surplus")
            ReceiptSlot(hint: ChargeWords.text("The car charges only from solar the home does not use, and may miss its goal."), receipt: receipt, outcome: outcome)
        }
        .sensoryFeedback(trigger: outcome?.tone) { _, tone in LevelBlock.feedback(tone) }
    }
}

/// The speed Charge now runs at, in amps, from the charger's floor to its
/// ceiling. Charge now starts at it; while Charge now runs, letting go
/// sends the new speed as the same hold, and the bar's receipt follows it.
struct SpeedBlock: View {
    let lp: Loadpoint
    let model: LoadpointsModel
    /// Where the finger left the slider, until the box has answered.
    @State private var held: Double?
    @State private var dragging = false

    var body: some View {
        let range = EVText.current(lp)
        let amps = held.map { Int($0.rounded()) } ?? model.speed(lp)
        VStack(alignment: .leading, spacing: 8) {
            Kicker(ChargeWords.text("Charging speed"))
            Text(ChargeText.speed(lp, amps: amps))
                .font(.title3.weight(.semibold).monospacedDigit())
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
            .disabled(model.holdSending(lp))
            .accessibilityValue(ChargeText.speed(lp, amps: amps))
            .accessibilityIdentifier("car.speed")
            Hint(ChargeWords.text("Charge now starts at this speed. While it runs, a new speed goes to FTW when you let go."), tone: Theme.ink2)
        }
        .sensoryFeedback(.selection, trigger: amps)
    }

    private func send(_ value: Double) {
        let lp = lp
        Task {
            await model.setSpeed(lp, amps: Int(value.rounded()))
            held = nil
        }
    }
}

/// The home battery's help for a while (`loadpoint.boost`): what it keeps
/// and for how long, then one button. While it runs the same rows say what
/// it keeps and the time left, and the button stops it, in the same place.
/// The line under it says why Start rests or why it stopped last, and gives
/// way to the receipt.
struct BatteryBlock: View {
    let lp: Loadpoint
    let model: LoadpointsModel
    let surplusOnly: Bool
    let nowMs: Double
    @State private var reservePct = ChargeText.reserveStart
    @State private var durationS = ChargeText.durationStart
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let on = lp.boostActive
        let sending = model.boostSending(lp)
        let hint = ChargeText.batteryHint(lp, surplusOnly: surplusOnly)
        VStack(alignment: .leading, spacing: 6) {
            Kicker(ChargeWords.text("Home battery"))
            Text(ChargeWords.text(on ? "The home battery may charge the car now." : "Let the home battery charge the car for a while."))
                .font(.subheadline.weight(on ? .semibold : .regular))
                .foregroundStyle(Theme.ink)
                .fixedSize(horizontal: false, vertical: true)
                .contentTransition(.opacity)
                .padding(.bottom, 2)
            row(ChargeWords.text(on ? "Keeps at least" : "Keep at least")) {
                if on {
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
            row(ChargeWords.text(on ? "Time left" : "For how long")) {
                if on, let until = lp.boostExpiresAtMs {
                    Text(ChargeText.left(untilMs: until, nowMs: nowMs))
                        .contentTransition(.numericText())
                } else {
                    Picker(ChargeWords.text("For how long"), selection: $durationS) {
                        ForEach(ChargeText.durations, id: \.self) { Text(ChargeText.duration($0)).tag($0) }
                    }
                    .pickerStyle(.menu)
                    .labelsHidden()
                    .tint(Theme.ink)
                    .accessibilityIdentifier("car.battery.duration")
                }
            }
            Button {
                Task {
                    if on {
                        await model.stopBoost(lp)
                    } else {
                        await model.startBoost(lp, reservePct: reservePct, durationS: durationS)
                    }
                }
            } label: {
                HStack(spacing: 8) {
                    Image(systemName: sending ? "circle.dotted" : (on ? "stop.fill" : "bolt.fill"))
                        .symbolEffect(.rotate, options: .repeating, isActive: sending)
                        .contentTransition(.symbolEffect(.replace))
                    Text(on ? ChargeWords.text("Stop") : ChargeWords.format("Start for %@", ChargeText.duration(durationS)))
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                }
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(Theme.ink)
                .frame(maxWidth: .infinity, minHeight: 44)
            }
            .buttonStyle(.glass)
            .disabled(sending || (!on && hint.blocks))
            .accessibilityValue(sending ? L("Sending to your box…") : "")
            .accessibilityIdentifier("car.battery.button")
            .padding(.top, 4)
            ReceiptSlot(hint: hint.text, receipt: model.receipt(boost: lp), outcome: model.outcome(boost: lp))
                .padding(.top, 4)
                .accessibilityElement(children: .contain)
                .accessibilityIdentifier("car.battery.slot")
        }
        .animation(Theme.spring, value: on)
        .sensoryFeedback(trigger: model.outcome(boost: lp)?.tone) { _, tone in LevelBlock.feedback(tone) }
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
                .contentTransition(.opacity)
            if !stacked { Spacer(minLength: 8) }
            content()
                .font(.subheadline.weight(.semibold).monospacedDigit())
                .foregroundStyle(Theme.ink)
        }
        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
        .accessibilityElement(children: .combine)
    }
}

/// Five down or five up from what the battery keeps. Two SwiftUI buttons,
/// not the system's Stepper: the car view's page-wide drag for the plan
/// took every touch from the Stepper's UIKit buttons, so neither moved the
/// figure (xorath, 21 Nov 2026). VoiceOver and Voice Control still meet a
/// Stepper.
struct ReserveSteps: View {
    @Binding var pct: Int

    var body: some View {
        HStack(spacing: 0) {
            step("minus", to: ChargeText.reserve(pct, up: false))
            Divider().frame(height: 18)
            step("plus", to: ChargeText.reserve(pct, up: true))
        }
        .background(Theme.raised, in: Capsule())
        .accessibilityRepresentation {
            Stepper(ChargeWords.text("Keep at least"), value: $pct, in: (ChargeText.reserves.first ?? 5)...(ChargeText.reserves.last ?? 95), step: 5)
                .accessibilityValue(AppWords.percent(Double(pct)))
        }
        .accessibilityIdentifier("car.battery.reserve")
    }

    private func step(_ symbol: String, to next: Int) -> some View {
        Button {
            withAnimation(Theme.spring) { pct = next }
        } label: {
            Image(systemName: symbol)
                .font(.body.weight(.semibold))
                .foregroundStyle(next == pct ? Theme.ink3 : Theme.ink)
                .frame(width: 46, height: 32)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(next == pct)
    }
}

/// Under a control: one quiet line, which gives way to the command's
/// receipt while one stands. Both keep their room, so nothing under them
/// moves when a receipt comes or goes.
struct ReceiptSlot: View {
    let hint: String
    let receipt: ReceiptLog?
    let outcome: EVText.Outcome?

    var body: some View {
        let shown = receipt != nil && outcome != nil
        ZStack(alignment: .topLeading) {
            ReceiptSpace()
            Text(hint)
                .font(.footnote)
                .foregroundStyle(Theme.ink2)
                .fixedSize(horizontal: false, vertical: true)
                .opacity(shown ? 0 : 1)
                .accessibilityHidden(shown)
            CommandReceipt(receipt: receipt ?? ReceiptLog(slots: [.sent, .accepted, .confirmed]), text: outcome?.text ?? " ", tone: outcome?.tone ?? .working)
                .opacity(shown ? 1 : 0)
                .accessibilityHidden(!shown)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .animation(Theme.spring, value: shown)
    }
}
