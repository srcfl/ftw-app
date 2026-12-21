import FTWKit
import SwiftUI

/// A home's devices, opened from the home once it is paired: the box looks
/// for devices on the home's network and the owner adds them one at a time,
/// Add, Add, Done. A device the look did not know is named by hand, inside
/// the same page. One device at a time, one prominent action at the foot,
/// the same quiet look as pairing.
struct DeviceSetupView: View {
    @State private var model: DeviceSetupModel
    /// The owner is done here, for now.
    let done: () -> Void
    /// What the owner typed to narrow the catalog.
    @State private var query = ""
    @Environment(\.openURL) private var openURL

    init(model: DeviceSetupModel, done: @escaping () -> Void) {
        _model = State(initialValue: model)
        self.done = done
    }

    var body: some View {
        if model.phase == .done, model.plan.offered, !model.nothingKnown {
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
                if let message = model.message, !fillingIn {
                    Problem(message).accessibilityIdentifier("devices.problem")
                }
            } foot: {
                foot
            }
            .task { if model.phase == .starting { await model.start() } }
        }
    }

    /// The owner fills in a device by hand. The form is taller than the
    /// screen, so what is wrong with it stands at the foot, over Add.
    private var fillingIn: Bool { model.phase == .choosing && model.chosen != nil }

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
        case .choosing:
            choosing.transition(Self.handOver)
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
                    // An address the owner typed was not found by anyone yet.
                    Text(offer.byHand ? L("Address on the home network") : L("Found on your network"))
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
                Text(L("You left them out for now. Add them any time under Settings, Add a device."))
                    .foregroundStyle(Theme.fgDim)
            } else if model.nothingKnown {
                Text(L("No devices found")).font(.title3.weight(.semibold)).foregroundStyle(Theme.fg)
                Text(L("The box looked on your home network and did not recognise an inverter, a meter or a charger."))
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
                Text(model.unknown.map { $0.port == 502 ? $0.ip : "\($0.ip):\($0.port)" }.joined(separator: "\n"))
                    .font(Theme.mono(.footnote, weight: .medium))
                    .foregroundStyle(Theme.fg)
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

    /// The owner picks a device the scan did not know, then says where it is.
    private var choosing: some View {
        VStack(alignment: .leading, spacing: 16) {
            if let choice = model.chosen {
                form(choice)
            } else if model.catalogLoading {
                Text(L("One moment…")).font(.callout).foregroundStyle(Theme.fgDim)
                    .frame(maxWidth: .infinity, alignment: .center)
                    .accessibilityIdentifier("devices.manual")
            } else if model.catalog.isEmpty {
                if model.message == nil {
                    Text(L("Your box has no list of devices to add by hand.")).foregroundStyle(Theme.fgDim)
                }
                assistantLink
            } else {
                list
            }
        }
        // The page's name beside its fields' and rows' own, not over them.
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("devices.manual")
    }

    private var list: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(L("Which device is it?")).font(.title3.weight(.semibold)).foregroundStyle(Theme.fg)
            TextField(L("Search"), text: $query)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .padding(12)
                .background(Theme.surfaceRaised, in: RoundedRectangle(cornerRadius: Theme.radius))
                .overlay(RoundedRectangle(cornerRadius: Theme.radius).stroke(Theme.line))
                .accessibilityIdentifier("devices.search")
            if !model.unknown.isEmpty { scanned }
            VStack(spacing: 0) {
                ForEach(model.matching(query)) { choice in
                    Button { model.pick(choice) } label: {
                        HStack(spacing: 12) {
                            Image(systemName: Self.symbol(choice.reads))
                                .foregroundStyle(Theme.solar)
                                .frame(width: 28)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(choice.name).foregroundStyle(Theme.fg)
                                Text(choice.hybrid ? L("Inverter and battery") : (choice.maker ?? ""))
                                    .font(.footnote)
                                    .foregroundStyle(Theme.fgDim)
                            }
                            Spacer()
                        }
                        .padding(14)
                        .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("devices.driver.\(choice.catalogID)")
                    if choice.id != model.matching(query).last?.id {
                        Divider().overlay(Theme.line)
                    }
                }
            }
            .background(Theme.surfaceRaised, in: RoundedRectangle(cornerRadius: Theme.radius))
            .overlay(RoundedRectangle(cornerRadius: Theme.radius).stroke(Theme.line))
        }
    }

    private func form(_ choice: DeviceSetupModel.DriverChoice) -> some View {
        let note = model.note(for: choice)
        return VStack(alignment: .leading, spacing: 14) {
            Text(choice.name).font(.title3.weight(.semibold)).foregroundStyle(Theme.fg)
            if let maker = choice.maker {
                Text(maker).font(.callout).foregroundStyle(Theme.fgDim)
            }
            VStack(alignment: .leading, spacing: 8) {
                ForEach(note.lines, id: \.self) { line in
                    Text(line).font(.callout).foregroundStyle(Theme.fgDim)
                }
                if choice.readsOnly {
                    Text(L("FTW reads this device. It does not steer it yet.")).font(.callout).foregroundStyle(Theme.fgDim)
                }
                if let hint = choice.setupHint, !hint.isEmpty {
                    Text(hint).font(.footnote).foregroundStyle(Theme.fgDim)
                }
            }
            if !model.unknown.isEmpty { scanned }
            VStack(spacing: 0) {
                field(L("Address on the home network"), text: Binding(get: { model.address }, set: { model.editAddress($0) }), placeholder: "192.168.1.50", id: "devices.address")
                Divider().overlay(Theme.line)
                field(L("Port"), text: Binding(get: { model.portText }, set: { model.portText = $0 }), placeholder: "502", id: "devices.port", digits: true)
                Text(choice.catalogID == "huawei" ? L("Usually 502. If it does not answer, try 6607.") : L("Usually 502."))
                    .font(.footnote)
                    .foregroundStyle(Theme.fgDim)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 16)
                    .padding(.bottom, 8)
                if let other = note.otherPort {
                    let shown = model.portText == "\(other)" ? 502 : other
                    Button(NodeWords.format("Use port %@", "\(shown)")) { model.usePort(shown) }
                        .buttonStyle(.quiet)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, 8)
                        .accessibilityIdentifier("devices.otherPort")
                }
                Divider().overlay(Theme.line)
                field(L("Unit ID"), text: Binding(get: { model.unitText }, set: { model.unitText = $0 }), placeholder: "1", id: "devices.unit", digits: true)
                Text(L("Usually 1."))
                    .font(.footnote)
                    .foregroundStyle(Theme.fgDim)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 16)
                    .padding(.bottom, 10)
            }
            .background(Theme.surfaceRaised, in: RoundedRectangle(cornerRadius: Theme.radius))
            .overlay(RoundedRectangle(cornerRadius: Theme.radius).stroke(Theme.line))
        }
    }

    /// Addresses the scan saw and did not recognise, so the owner does not have to hunt for one.
    private var scanned: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(L("Not recognised yet")).font(.footnote).foregroundStyle(Theme.fgMuted)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(model.unknown) { device in
                        let label = device.port == 502 ? device.ip : "\(device.ip):\(device.port)"
                        Button(label) { model.use(device) }
                            .buttonStyle(.bordered)
                            .tint(model.address == device.ip ? Theme.accentFill : Theme.fgDim)
                            .accessibilityIdentifier("devices.unknown.\(device.ip)")
                    }
                }
            }
        }
    }

    private func field(_ label: String, text: Binding<String>, placeholder: String, id: String, digits: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label).font(.footnote).foregroundStyle(Theme.fgDim)
            TextField(placeholder, text: text)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .keyboardType(digits ? .numberPad : .numbersAndPunctuation)
                .font(Theme.mono(.body, weight: .medium))
                .accessibilityIdentifier(id)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
    }

    /// How to let an assistant in, for someone who would rather not fill the form.
    private var assistantLink: some View {
        Button(AboutWords.text("Ask your AI assistant")) { openURL(Origin.assistantURL()) }
            .buttonStyle(.quiet)
            .accessibilityIdentifier("devices.assistant")
    }

    // MARK: the foot

    @ViewBuilder private var foot: some View {
        switch model.phase {
        case .starting, .looking:
            // By hand is there at once: nobody waits for a look to name a
            // device they know.
            Button(L("Add a device by hand")) { Task { await model.beginManual() } }
                .buttonStyle(.quiet)
                .accessibilityIdentifier("devices.addByHand")
            Button(L("Set up later")) { done() }
                .buttonStyle(.quiet)
                .accessibilityIdentifier("devices.later")
        case .offering, .trying, .adding, .skipping:
            SetupButton(model.phase == .trying ? L("Trying…") : model.phase == .adding ? L("Adding…") : L("Add")) {
                Task { await model.add() }
            }
            .disabled(model.phase != .offering)
            .accessibilityIdentifier("devices.add")
            if model.current?.byHand == true {
                Button(L("Back")) { model.back() }
                    .buttonStyle(.quiet)
                    .disabled(model.phase != .offering)
                    .accessibilityIdentifier("devices.back")
            } else {
                Button(L("Skip")) { Task { await model.skip() } }
                    .buttonStyle(.quiet)
                    .disabled(model.phase != .offering)
                    .accessibilityIdentifier("devices.skip")
            }
        case .done:
            if model.nothingKnown {
                SetupButton(L("Add a device")) { Task { await model.beginManual() } }
                    .accessibilityIdentifier("devices.addByHand")
                assistantLink
                Button(L("Look again")) { Task { await model.start() } }
                    .buttonStyle(.quiet)
                    .accessibilityIdentifier("devices.lookAgain")
                Button(L("Go to my home")) { done() }
                    .buttonStyle(.quiet)
                    .accessibilityIdentifier("devices.done")
            } else {
                SetupButton(L("Go to my home")) { done() }
                    .accessibilityIdentifier("devices.done")
                // This page is the one way to add a device, so by hand is
                // always inside it: a device the look cannot see is named
                // here.
                Button(L("Add a device")) { Task { await model.beginManual() } }
                    .buttonStyle(.quiet)
                    .accessibilityIdentifier("devices.addByHand")
            }
        case .choosing:
            if model.chosen != nil {
                if let message = model.message {
                    Problem(message)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .accessibilityIdentifier("devices.problem")
                }
                SetupButton(L("Add")) {
                    if model.confirmManual() { Task { await model.add() } }
                }
                .disabled(model.address.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                .accessibilityIdentifier("devices.add")
            }
            // From a list opened beside a look, Back returns to the look.
            Button(L("Back")) { if model.backLooksAgain { Task { await model.start() } } else { model.back() } }
                .buttonStyle(.quiet)
                .accessibilityIdentifier("devices.back")
        case .failed:
            SetupButton(L("Try again")) { Task { await model.start() } }
                .accessibilityIdentifier("devices.again")
            Button(L("Add a device by hand")) { Task { await model.beginManual() } }
                .buttonStyle(.quiet)
                .accessibilityIdentifier("devices.addByHand")
            assistantLink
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
            if name == "huawei" || name == "solis" {
                return .object([("ok", .bool(true)), ("readings", .array([.object([("type", .string("pv")), ("raw_w", .number(2_400))])]))])
            }
            return .object([("ok", .bool(true)), ("readings", .array([.object([("type", .string(name == "garo" ? "ev" : "meter")), ("raw_w", .number(-640))])]))])
        case (.get, "/api/drivers/catalog"):
            return Self.catalog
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

    /// Huawei and Solis, as `GET /api/drivers/catalog` lists them, so the
    /// manual path can be walked on this pretend box.
    private static let catalog: JSON = .object([("entries", .array([
        catalogEntry("huawei", "Huawei SUN2000 Hybrid Inverter", maker: "Huawei", reads: ["meter", "pv", "battery"], readOnly: true, hint: "Ask your installer to set Modbus TCP on the SDongle to Enable (unrestricted) in FusionSolar."),
        catalogEntry("solis", "Solis hybrid inverter", maker: "Ginlong Solis", reads: ["meter", "pv", "battery"], readOnly: false, hint: "Fit an S2-WL-ST Wi-Fi/LAN logger and connect its LAN port to your router; it serves Modbus TCP on port 502."),
        catalogEntry("sungrow", "Sungrow hybrid inverter", maker: "Sungrow", reads: ["meter", "pv", "battery"], readOnly: false, hint: nil),
    ]))])

    private static func catalogEntry(_ id: String, _ name: String, maker: String, reads: [String], readOnly: Bool, hint: String?) -> JSON {
        var fields: [(String, JSON)] = [
            ("id", .string(id)), ("name", .string(name)), ("manufacturer", .string(maker)),
            ("path", .string("drivers/\(id).lua")), ("filename", .string("\(id).lua")),
            ("protocols", .array([.string("modbus")])),
            ("capabilities", .array(reads.map { .string($0) })),
            ("read_only", .bool(readOnly)), ("version", .string("2.2.2")),
            ("connection_defaults", .object([("port", .number(502)), ("unit_id", .number(1))])),
        ]
        if let hint { fields.append(("setup_hint", .string(hint))) }
        return .object(fields)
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
