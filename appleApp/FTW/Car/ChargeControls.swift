import FTWKit
import SwiftUI

// The small controls the car view and the Charge now sheet share. Each is
// one command with its receipt, as the bar's are, and only an owner's phone
// shows them.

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
            ReceiptSlot(hint: "", receipt: receipt, outcome: outcome)
        }
        .haptic(trigger: outcome?.tone) { _, tone in tone?.haptic }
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
