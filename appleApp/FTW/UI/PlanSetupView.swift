import FTWKit
import SwiftUI

/// "Turn on the plan": three answers and one button, after the devices, in a
/// home with a battery FTW can control.
struct PlanSetupView: View {
    @Bindable var plan: PlanSetupModel
    let done: () -> Void
    @FocusState private var typing: String?

    var body: some View {
        SetupPage(title: L("Turn on the plan")) {
            VStack(alignment: .leading, spacing: 20) {
                Text(L("FTW charges your battery when power is cheap and uses it when power costs more."))
                    .foregroundStyle(Theme.fgDim)
                VStack(spacing: 0) {
                    choice(L("Price area"), plan.area?.label, plan.areas, \.label) { plan.area = $0 }
                        .accessibilityIdentifier("plan.area")
                    line
                    choice(L("Main fuse"), plan.fuse?.label, PlanSetupModel.fuses, \.label) { plan.fuse = $0 }
                        .accessibilityIdentifier("plan.fuse")
                    ForEach($plan.batteries) { $battery in
                        line
                        // With one battery there is nothing to tell apart.
                        row(plan.batteries.count == 1 ? L("Battery") : battery.name) {
                            TextField("0", text: $battery.size)
                                .keyboardType(.decimalPad)
                                .multilineTextAlignment(.trailing)
                                .focused($typing, equals: battery.id)
                                .accessibilityIdentifier("plan.size")
                            Text("kWh").foregroundStyle(Theme.fgDim)
                        }
                        .contentShape(.rect)
                        .onTapGesture { typing = battery.id }
                    }
                }
                .background(Theme.surfaceRaised, in: RoundedRectangle(cornerRadius: Theme.radius))
                .overlay(RoundedRectangle(cornerRadius: Theme.radius).stroke(Theme.line))
                .disabled(plan.turningOn)
                Text(plan.turningOn
                    ? L("The box saves this and restarts. It takes about half a minute.")
                    : L("Your network contract says which fuse you have. FTW never sells from the battery unless you allow it."))
                    .font(.footnote)
                    .foregroundStyle(Theme.fgDim)
                if let message = plan.message {
                    Problem(message).accessibilityIdentifier("plan.problem")
                }
            }
        } foot: {
            SetupButton(plan.turningOn ? L("Turning on…") : L("Turn on the plan")) {
                typing = nil
                Task { await plan.turnOn() }
            }
            .disabled(!plan.ready || plan.turningOn)
            .accessibilityIdentifier("plan.turnOn")
            Button(L("Later")) { done() }
                .buttonStyle(.quiet)
                .disabled(plan.turningOn)
                .accessibilityIdentifier("plan.later")
        }
        .onChange(of: plan.isOn) { if plan.isOn { done() } }
    }

    private var line: some View { Divider().overlay(Theme.line).padding(.leading, 16) }

    private func row(_ label: String, @ViewBuilder _ value: () -> some View) -> some View {
        HStack(spacing: 8) {
            Text(label).foregroundStyle(Theme.fg)
            Spacer(minLength: 12)
            value()
        }
        .padding(.horizontal, 16)
        .frame(minHeight: 52)
    }

    /// One answer out of a menu, its groups with a line between them.
    private func choice<T: Hashable>(_ label: String, _ chosen: String?, _ groups: [[T]], _ name: KeyPath<T, String>, _ choose: @escaping (T) -> Void) -> some View {
        Menu {
            ForEach(groups, id: \.self) { group in
                Section { ForEach(group, id: \.self) { option in Button(option[keyPath: name]) { choose(option) } } }
            }
        } label: {
            row(label) {
                Text(chosen ?? L("Choose")).foregroundStyle(chosen == nil ? Theme.fgMuted : Theme.fgDim)
                Image(systemName: "chevron.up.chevron.down").font(.footnote).foregroundStyle(Theme.fgMuted)
            }
            .contentShape(.rect)
        }
        .menuOrder(.fixed)
        .accessibilityLabel(label)
        .accessibilityValue(chosen ?? L("Choose"))
    }
}
