import FTWKit
import SwiftUI

/// One grant: who, what it may do, until when, and when it last called.
/// Any change is signed with Face ID, narrowing included; removing it is
/// one tap.
struct GrantView: View {
    let app: AppModel
    let access: AccessModel
    let id: String
    @State private var scopes: Set<String> = []
    @State private var control = false
    @State private var ops: Set<String> = []
    @State private var setup = false
    @State private var lengthMs: Int64 = 0
    @State private var loaded = false
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        if let row = access.row(id) {
            form(row)
                .onAppear { load(row) }
                .onChange(of: row.epoch) { load(row) }
        } else {
            // Removed, here or elsewhere.
            Color.clear.onAppear { dismiss() }
        }
    }

    private func load(_ row: AgentRow) {
        scopes = Set(row.scopes).subtracting(AccessWire.controlScopes).subtracting([AccessWire.scopeSetup])
        control = row.hasControl
        ops = Set(row.ops)
        setup = row.scopes.contains(AccessWire.scopeSetup)
        lengthMs = 0
        loaded = true
    }

    private func form(_ row: AgentRow) -> some View {
        let now = Date().timeIntervalSince1970 * 1000
        let reads = (Contract.agentRoleScopes[row.role] ?? []).filter { !AccessWire.controlScopes.contains($0) && $0 != AccessWire.scopeSetup }
        let lengths = Grant.lengths(role: row.role, boxMs: access.boxLongestMs(row.role))
        return List {
            Section {
                VStack(alignment: .leading, spacing: 6) {
                    Text(AccessWords.name(row)).font(.title2.weight(.bold))
                    let place = access.place(row)
                    if !place.isEmpty {
                        Text(place)
                            .foregroundStyle(Theme.ink2)
                            .textSelection(.enabled)
                    }
                    if let verified = access.verified(row), !row.isSupport {
                        Label(AccessWords.text(verified ? "Verified by FTW Cloud" : "Not verified"),
                              systemImage: verified ? "checkmark.seal.fill" : "exclamationmark.triangle.fill")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(verified ? Theme.ink : Theme.alarm)
                    }
                    if let problem = access.problem(row) {
                        Text(problem).font(.callout).foregroundStyle(Theme.ink2)
                    }
                }
                .padding(.vertical, 4)
                LabeledContent(AccessWords.text("Ends"), value: AccessWords.ends(row.expiresAtMs, nowMs: now))
                    .accessibilityIdentifier("grant.ends")
                LabeledContent(AccessWords.text("Last used"), value: AccessWords.lastCall(row.lastSeenMs, nowMs: now))
                LabeledContent(AccessWords.text("Approved"), value: AccessWords.approvedWhere(row, me: access.signedFor.deviceID))
            }

            Section(AccessWords.text("May")) {
                ForEach(AccessWords.ordered(reads), id: \.self) { scope in
                    Toggle(AccessWords.scope(scope), isOn: Binding(
                        get: { scopes.contains(scope) },
                        set: { on in if on { scopes.insert(scope) } else { scopes.remove(scope) } }
                    ))
                    .tint(Theme.live)
                }
            }

            if row.role != Contract.roleRelease {
                Section {
                    Toggle(AccessWords.text("Allow setup"), isOn: $setup)
                        .tint(Theme.live)
                        .accessibilityIdentifier("grant.setup")
                } footer: {
                    Text(AccessWords.text("Off until you choose it. This includes equipment names and connection settings. Review and confirm the exact draft before it saves, and confirm any restart separately. Equipment settings can affect operation; the box keeps its safety checks."))
                }
            }

            if row.role != Contract.roleRelease {
                let canTurnOn = row.hasControl || !(access.asked(row)?.askedOps.isEmpty ?? true)
                Section {
                    Toggle(AccessWords.text("Control"), isOn: Binding(get: { control }, set: { on in
                        control = on
                        // Turned on again, it gets what it had or what its
                        // client asked for, within what the box takes.
                        if on { ops = row.hasControl ? Set(row.ops) : Set(access.asked(row)?.askedOps ?? []).intersection(access.choices(row)) }
                    }))
                        .tint(Theme.live)
                        .disabled(!canTurnOn)
                } footer: {
                    let g = grant(row)
                    if !canTurnOn {
                        Text(AccessWords.text("Add it again from its page to let it control."))
                    } else {
                        Text(control ? AccessWords.control(g.caps, scopes: g.scopes) : AccessWords.text(setup ? "Short control actions are off." : "Off: it reads and changes nothing."))
                    }
                }
                if control {
                    Section(AccessWords.text("With control it may")) {
                        ForEach(access.choices(row), id: \.self) { op in
                            Toggle(isOn: Binding(
                                get: { ops.contains(op) },
                                set: { on in if on { ops.insert(op) } else { ops.remove(op) } }
                            )) {
                                Label(AccessWords.op(op), systemImage: Contract.agentOps[op] == AccessWire.scopeHold ? "bolt" : "hand.raised")
                            }
                            .tint(Theme.live)
                        }
                    }
                }
            }

            Section {
                Picker(AccessWords.text("Renew for"), selection: $lengthMs) {
                    Text(AccessWords.until(row.expiresAtMs, nowMs: now)).tag(Int64(0))
                    ForEach(lengths, id: \.self) { Text(AccessWords.length($0)).tag($0) }
                }
            } footer: {
                if let help = access.help { Text(help).foregroundStyle(Theme.alarm) }
            }

            Section {
                Button(role: .destructive) {
                    // Gone from the list at once; back there with the
                    // box's reason if it refuses.
                    access.remove(row)
                    dismiss()
                } label: {
                    Label(AccessWords.text("Remove access"), systemImage: "xmark.circle")
                }
                .accessibilityIdentifier("grant.remove")
            }
        }
        .scrollContentBackground(.hidden)
        .background(Theme.surface)
        .navigationTitle(AccessWords.name(row))
        .navigationBarTitleDisplayMode(.inline)
        .safeAreaInset(edge: .bottom) {
            if loaded, changed(row) {
                Button {
                    Task { await access.widen(row, to: grant(row)) }
                } label: {
                    HStack(spacing: 8) {
                        if access.working == row.id { ProgressView().tint(Theme.onAccent) } else { Image(systemName: Biometry.symbol) }
                        Text(AccessWords.format("Save with %@", AccessWords.biometry))
                    }
                }
                .buttonStyle(FTWButtonStyle(kind: .primary))
                .disabled(grant(row).scopes.isEmpty || access.working != nil)
                .padding(16)
                .background(Theme.surface)
                .transition(.move(edge: .bottom).combined(with: .opacity))
                .accessibilityIdentifier("grant.save")
            }
        }
        .animation(Theme.spring, value: changed(row))
    }

    private func grant(_ row: AgentRow) -> Grant {
        Grant.changing(row, asked: access.asked(row), reads: scopes, setup: setup, ops: control ? ops : [], lengthMs: lengthMs)
    }

    private func changed(_ row: AgentRow) -> Bool {
        scopes != Set(row.scopes).subtracting(AccessWire.controlScopes).subtracting([AccessWire.scopeSetup]) || setup != row.scopes.contains(AccessWire.scopeSetup) || control != row.hasControl || control && ops != Set(row.ops) || lengthMs != 0
    }
}
