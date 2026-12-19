import FTWKit
import SwiftUI

/// The last step of a new box's first minute: the box looks for devices on
/// the home's network and the owner adds them one at a time, Add, Add, Done.
/// One device at a time, one prominent action at the foot, the same quiet
/// look as pairing.
struct DeviceSetupView: View {
    @State private var model: DeviceSetupModel
    /// The owner is done here, for now.
    let done: () -> Void

    init(model: DeviceSetupModel, done: @escaping () -> Void) {
        _model = State(initialValue: model)
        self.done = done
    }

    var body: some View {
        if model.phase == .done, model.plan.offered {
            PlanSetupView(plan: model.plan, done: done)
        } else {
            // The search stands in the middle of the page; what it finds is
            // read from the top.
            SetupPage(title: L("Your devices"), middle: searching) {
                content
                    .frame(maxWidth: .infinity, alignment: .leading)
                    // What a tried device read, and a sentence, come in
                    // softly; the parts hand over by their transitions.
                    .animation(.easeOut(duration: 0.25), value: model.reading)
                if let message = model.message {
                    Problem(message).accessibilityIdentifier("devices.problem")
                }
            } foot: {
                foot
            }
            .task { if model.phase == .starting { await model.start() } }
        }
    }

    // MARK: the page

    /// One part at a time: the last fades out quickly before the next comes
    /// in, so the two never show over each other.
    @ViewBuilder private var content: some View {
        switch model.phase {
        case .starting, .looking:
            looking.transition(Self.handOver)
        case .offering, .trying, .adding, .skipping:
            if let offer = model.current { offerCard(offer) }
        case .done:
            summary.transition(Self.handOver)
        case .failed:
            EmptyView()
        }
    }

    private static let handOver = AnyTransition.asymmetric(
        insertion: .opacity.animation(.easeOut(duration: 0.3).delay(0.14)),
        removal: .opacity.animation(.easeIn(duration: 0.12))
    )

    /// The box is looking for devices: nothing to read yet.
    private var searching: Bool { model.phase == .starting || model.phase == .looking }

    private var looking: some View {
        VStack(spacing: 22) {
            SearchRing()
                .frame(width: 120, height: 120)
                .frame(maxWidth: .infinity)
            VStack(spacing: 6) {
                Text(L("Looking for devices on your network…"))
                    .font(.title3.weight(.semibold))
                    .foregroundStyle(Theme.fg)
                Text(L("This can take up to a minute."))
                    .font(.callout)
                    .foregroundStyle(Theme.fgDim)
            }
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
        }
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("devices.looking")
    }

    private func offerCard(_ offer: DeviceSetupModel.Offer) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(NodeWords.format("%@ of %@", "\(model.index + 1)", "\(model.offers.count)").uppercased())
                .font(Theme.mono(.caption, weight: .medium))
                .tracking(1.2)
                .foregroundStyle(Theme.fgMuted)
                .accessibilityIdentifier("devices.count")
            VStack(alignment: .leading, spacing: 16) {
                HStack(spacing: 14) {
                    Image(systemName: Self.symbol(offer.reads))
                        .font(.title2)
                        .foregroundStyle(Theme.solar)
                        .frame(width: 48, height: 48)
                        .background(Theme.solar.opacity(0.14), in: Circle())
                    VStack(alignment: .leading, spacing: 3) {
                        Text(offer.name)
                            .font(.title3.weight(.semibold))
                            .foregroundStyle(Theme.fg)
                        if let detail = [offer.maker, offer.model].compactMap({ $0 }).joined(separator: " · ").nilIfEmpty {
                            Text(detail).font(.callout).foregroundStyle(Theme.fgDim)
                        }
                    }
                }
                HStack {
                    Text(L("Found on your network"))
                        .font(.footnote)
                        .foregroundStyle(Theme.fgDim)
                    Spacer()
                    Text(offer.address)
                        .font(Theme.mono(.footnote, weight: .medium))
                        .foregroundStyle(Theme.fgMuted)
                }
                if let reading = model.reading {
                    Label(reading, systemImage: "checkmark.circle.fill")
                        .font(.callout.weight(.medium))
                        .foregroundStyle(Theme.fg)
                        .accessibilityIdentifier("devices.reading")
                }
                if offer.canMeasureHome {
                    Divider().overlay(Theme.line)
                    Toggle(isOn: $model.measuresHome) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(L("Measures the whole home")).font(.body)
                            Text(L("The meter where the home meets the grid."))
                                .font(.footnote)
                                .foregroundStyle(Theme.fgDim)
                        }
                    }
                    .disabled(model.phase != .offering)
                    .accessibilityIdentifier("devices.measuresHome")
                }
            }
            .padding(18)
            .background(Theme.surfaceRaised, in: RoundedRectangle(cornerRadius: Theme.radius))
            .overlay(RoundedRectangle(cornerRadius: Theme.radius).stroke(Theme.line))
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("devices.offer")
        }
        .id(offer.id)
        .transition(.asymmetric(
            insertion: .move(edge: .trailing).combined(with: .opacity).animation(Theme.spring.delay(0.14)),
            removal: .opacity.animation(.easeIn(duration: 0.12))
        ))
    }

    private var summary: some View {
        VStack(alignment: .leading, spacing: 14) {
            if model.leftAllOut {
                // Found, and every one left out: not "none found".
                Text(L("No devices added")).font(.title3.weight(.semibold)).foregroundStyle(Theme.fg)
                Text(L("You left them out for now. Add them any time under Settings, Look for devices."))
                    .foregroundStyle(Theme.fgDim)
            } else if model.added.isEmpty, model.alreadySetUp.isEmpty {
                Text(L("No devices found")).font(.title3.weight(.semibold)).foregroundStyle(Theme.fg)
                Text(L("Your box found no devices it knows on your network. You can set them up on the box's page."))
                    .foregroundStyle(Theme.fgDim)
            } else {
                Text(L("Your home is set up.")).font(.title3.weight(.semibold)).foregroundStyle(Theme.fg)
            }
            VStack(spacing: 0) {
                ForEach(model.offers) { offer in
                    row(offer, outcome: model.outcomes[offer.id])
                }
                ForEach(model.alreadySetUp) { offer in
                    row(offer, outcome: nil, already: true)
                }
            }
            .background(Theme.surfaceRaised, in: RoundedRectangle(cornerRadius: Theme.radius))
            .overlay(RoundedRectangle(cornerRadius: Theme.radius).stroke(Theme.line))
            .opacity(model.offers.isEmpty && model.alreadySetUp.isEmpty ? 0 : 1)
            if let why = model.plan.onlyMeasures {
                Text(why).foregroundStyle(Theme.fg).accessibilityIdentifier("devices.onlyMeasures")
            }
            if model.unrecognised > 0 {
                Text(NodeWords.format("%@ more answered that FTW does not know yet.", "\(model.unrecognised)"))
                    .font(.footnote)
                    .foregroundStyle(Theme.fgDim)
            }
        }
        .accessibilityIdentifier("devices.summary")
    }

    private func row(_ offer: DeviceSetupModel.Offer, outcome: DeviceSetupModel.Outcome?, already: Bool = false) -> some View {
        HStack(spacing: 12) {
            Image(systemName: Self.symbol(offer.reads))
                .foregroundStyle(Theme.solar)
                .frame(width: 28)
            VStack(alignment: .leading, spacing: 2) {
                Text(offer.name).foregroundStyle(Theme.fg)
                Text(offer.address).font(Theme.mono(.caption)).foregroundStyle(Theme.fgMuted)
            }
            Spacer()
            switch outcome {
            case .added(let reading):
                VStack(alignment: .trailing, spacing: 2) {
                    Label(L("Added"), systemImage: "checkmark").font(.callout.weight(.medium)).foregroundStyle(Theme.fg)
                    if let reading { Text(reading).font(.caption).foregroundStyle(Theme.fgDim) }
                }
            case .skipped:
                Text(L("Skipped")).font(.callout).foregroundStyle(Theme.fgMuted)
            case nil:
                Text(already ? L("Already set up") : "").font(.callout).foregroundStyle(Theme.fgMuted)
            }
        }
        .padding(14)
    }

    // MARK: the foot

    @ViewBuilder private var foot: some View {
        switch model.phase {
        case .starting, .looking:
            Button(L("Set up later")) { done() }
                .buttonStyle(.quiet)
                .accessibilityIdentifier("devices.later")
        case .offering, .trying, .adding, .skipping:
            SetupButton(model.phase == .trying ? L("Trying…") : model.phase == .adding ? L("Adding…") : L("Add")) {
                Task { await model.add() }
            }
            .disabled(model.phase != .offering)
            .accessibilityIdentifier("devices.add")
            Button(L("Skip")) { Task { await model.skip() } }
                .buttonStyle(.quiet)
                .disabled(model.phase != .offering)
                .accessibilityIdentifier("devices.skip")
        case .done:
            SetupButton(L("Go to my home")) { done() }
                .accessibilityIdentifier("devices.done")
        case .failed:
            SetupButton(L("Try again")) { Task { await model.start() } }
                .accessibilityIdentifier("devices.again")
            Button(L("Set up later")) { done() }
                .buttonStyle(.quiet)
                .accessibilityIdentifier("devices.later")
        }
    }

    /// The picture for what a device reads, by what matters most.
    static func symbol(_ reads: [String]) -> String {
        if reads.contains("pv") { return "sun.max.fill" }
        if reads.contains("battery") { return "battery.75percent" }
        if reads.contains("ev") { return "ev.charger.fill" }
        if reads.contains("meter") { return "gauge.with.dots.needle.67percent" }
        return "cpu"
    }
}

/// A step of the setup: its headline, its one part, and the actions at the
/// foot.
struct SetupPage<Content: View, Foot: View>: View {
    let title: String
    var middle = false
    @ViewBuilder let content: Content
    @ViewBuilder let foot: Foot

    var body: some View {
        NavigationStack {
            GeometryReader { geo in
                ScrollView {
                    VStack(alignment: .leading, spacing: 20) {
                        Text(title)
                            .font(.largeTitle.weight(.bold))
                            .foregroundStyle(Theme.fg)
                            .accessibilityAddTraits(.isHeader)
                        if middle { Spacer(minLength: 0) }
                        content
                        if middle {
                            Spacer(minLength: 0)
                            // The headline's height again, so the middle is
                            // the page's and not what is left under it.
                            Color.clear.frame(height: 64)
                        }
                    }
                    .padding(.horizontal, 20)
                    .padding(.top, 24)
                    .frame(maxWidth: 520)
                    .frame(maxWidth: .infinity, minHeight: geo.size.height, alignment: .top)
                }
                .scrollBounceBehavior(.basedOnSize)
            }
            .background(Theme.surface)
            .safeAreaBar(edge: .bottom) {
                // The actions swap at once: two sets never cross on the bar.
                VStack(spacing: 8) { foot }
                    .padding(.horizontal, 20)
                    .padding(.vertical, 10)
                    .frame(maxWidth: 520)
                    .dynamicTypeSize(...DynamicTypeSize.accessibility1)
            }
        }
    }
}

/// The one prominent action of a setup step.
struct SetupButton: View {
    let label: String
    let action: () -> Void

    init(_ label: String, _ action: @escaping () -> Void) {
        self.label = label
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            Text(label)
                .font(.body.weight(.semibold))
                .frame(maxWidth: .infinity)
                .contentTransition(.opacity)
        }
        .buttonStyle(.glassProminent)
        .controlSize(.large)
        .tint(Theme.accentFill)
        .foregroundStyle(Theme.onAccent)
    }
}

/// A point of light going round a fine ring, as pairing looks for a box.
private struct SearchRing: View {
    @Environment(\.accessibilityReduceMotion) private var still

    var body: some View {
        TimelineView(.animation(paused: still)) { tick in
            let turn = still ? 0 : (tick.date.timeIntervalSinceReferenceDate / 2.6).truncatingRemainder(dividingBy: 1)
            ZStack {
                Circle().stroke(Theme.line, lineWidth: 1)
                Circle()
                    .trim(from: 0, to: 0.24)
                    .stroke(
                        AngularGradient(colors: [Theme.solar.opacity(0), Theme.solar.opacity(0.9)], center: .center,
                                        startAngle: .degrees(0), endAngle: .degrees(86)),
                        style: StrokeStyle(lineWidth: 1.5, lineCap: .round)
                    )
                    .rotationEffect(.degrees(-90 + 360 * turn))
            }
        }
        .accessibilityHidden(true)
    }
}

private extension String {
    var nilIfEmpty: String? { isEmpty ? nil : self }
}

#if DEBUG
/// A pretend box for the simulator's device setup (`-FTWDeviceSetup
/// pretend`): it looks for two seconds and finds a meter, a hybrid inverter,
/// a charger and a port nobody recognises. The meter and the charger answer
/// at once; the hybrid on the second try.
@MainActor
final class PretendSetupBox: DeviceSetupBox {
    private var looked: Date?
    private var tries = 0
    private var added: [String] = []
    private var turnedOn: Date?

    static func fromLaunch() -> PretendSetupBox? {
        UserDefaults.standard.string(forKey: "FTWDeviceSetup") == "pretend" ? PretendSetupBox() : nil
    }

    func call(_ method: APIMethod, _ path: String, body: JSON?) async throws -> JSON? {
        try await Task.sleep(for: .milliseconds(300))
        switch (method, path) {
        case (.post, "/api/discovery"):
            looked = Date()
            return .object([("state", .string("scanning"))])
        case (.get, "/api/discovery"):
            guard let looked, Date().timeIntervalSince(looked) > 2 else { return .object([("state", .string("scanning"))]) }
            return .object([("state", .string("done")), ("site_meter", .bool(false)), ("devices", .array([
                Self.device("192.168.1.21", "Grid meter", maker: "Eastron", model: "SDM630", reads: ["meter"]),
                Self.device("192.168.1.20", "Hybrid inverter", maker: "Sungrow", model: "SH10RT", reads: ["meter", "pv", "battery"]),
                Self.device("192.168.1.23", "EV charger", maker: "Garo", model: nil, reads: ["ev"]),
                .object([("ip", .string("192.168.1.30")), ("port", .number(502)), ("protocol", .string("modbus"))]),
            ]))])
        case (.post, "/api/drivers/test"):
            try await Task.sleep(for: .seconds(1.2))
            let name = body?["name"]?.string ?? ""
            if name == "hybrid" {
                tries += 1
                if tries == 1 { return .object([("ok", .bool(false))]) }
                return .object([("ok", .bool(true)), ("readings", .array([.object([("type", .string("pv")), ("raw_w", .number(3_420))])]))])
            }
            return .object([("ok", .bool(true)), ("readings", .array([.object([("type", .string(name == "garo" ? "ev" : "meter")), ("raw_w", .number(-640))])]))])
        case (.post, "/api/devices/add"):
            added.append(body?["driver"]?["name"]?.string ?? "")
            return .object([("status", .string("ok"))])
        case (_, "/api/setup/plan"):
            if method == .post { turnedOn = Date() }
            let since = turnedOn.map { Date().timeIntervalSince($0) }
            // The hybrid is the one FTW can control.
            return .object([
                ("state", .string(since == nil ? "off" : since! < 4 ? "working" : "on")), ("site_meter", .bool(true)),
                ("devices", .array(added.contains("hybrid") ? [.object([("driver", .string("hybrid")), ("name", .string("Hybrid inverter"))])] : [])),
            ])
        case (.get, "/api/prices/zones"):
            let zones = [("FI", "Finland", "Finland"), ("NO1", "Norway", "Norway — Oslo"), ("SE3", "Sweden", "Sweden — Stockholm"), ("SE4", "Sweden", "Sweden — Malmö")]
            return .object([("zones", .array(zones.map { .object([("code", .string($0.0)), ("country", .string($0.1)), ("name", .string($0.2))]) }))])
        default:
            return nil
        }
    }

    private static func device(_ ip: String, _ name: String, maker: String, model: String?, reads: [String]) -> JSON {
        let id = name.split(separator: " ").first.map { $0.lowercased() } ?? "device"
        var suggestion: [(String, JSON)] = [
            ("name", .string(name)), ("manufacturer", .string(maker)),
            ("capabilities", .array(reads.map { .string($0) })),
            ("driver", .object([("name", .string(id == "grid" ? "meter" : id == "ev" ? "garo" : id)), ("lua", .string("\(id).lua"))])),
        ]
        if let model { suggestion.append(("model", .string(model))) }
        return .object([("ip", .string(ip)), ("port", .number(502)), ("protocol", .string("modbus")), ("suggestion", .object(suggestion))])
    }
}
#endif
