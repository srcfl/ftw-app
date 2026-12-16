import Foundation
import Observation

/// What the device setup asks the box. `SiteModel` answers through the box's
/// own API (`callBox`, which runs Face ID when the box asks for it); a test
/// answers by itself.
@MainActor
public protocol DeviceSetupBox: AnyObject {
    func call(_ method: APIMethod, _ path: String, body: JSON?) async throws -> JSON?
}

extension SiteModel: DeviceSetupBox {
    public func call(_ method: APIMethod, _ path: String, body: JSON?) async throws -> JSON? {
        try await callBox(method, path, body: body)
    }
}

/// The last step of a new box's first minute: the box looks for devices on
/// the home's network, and the owner adds the ones it recognises, one at a
/// time: Add, Add, Done. Proposed, with Bluetooth setup.
///
/// The box does the work (srcfl/ftw, `/api/discovery`): it scans, names what
/// a driver recognises and hands over the driver block it would save. The
/// phone reads that block back to the box to try it (`/api/drivers/test`),
/// shows what it read, and adds it (`/api/devices/add`). The phone knows
/// nothing of drivers.
@Observable
@MainActor
public final class DeviceSetupModel {
    public enum Phase: Equatable, Sendable {
        /// Asking the box to look.
        case starting
        /// The box is looking; a minute or so.
        case looking
        /// One device on offer: `current`.
        case offering
        /// Trying the device on offer before it is added.
        case trying
        /// Adding it.
        case adding
        /// Leaving it out.
        case skipping
        /// Nothing more to offer.
        case done
        /// The box could not look, with `message` saying why.
        case failed
    }

    /// A device the box recognised.
    public struct Offer: Equatable, Identifiable, Sendable {
        public let id: String
        public let name: String
        public let maker: String?
        public let model: String?
        public let address: String
        /// What it reads: meter, pv, battery, ev...
        public let reads: [String]
        /// The name it is set up under already, when it is.
        public let configured: String?
        let driver: JSON

        /// It can measure the whole home: a meter.
        public var canMeasureHome: Bool { reads.contains("meter") }
    }

    /// How an offer ended.
    public enum Outcome: Equatable, Sendable {
        case added(reading: String?)
        case skipped
    }

    public private(set) var phase: Phase = .starting
    /// The devices to add, in the order the box found them.
    public private(set) var offers: [Offer] = []
    public private(set) var index = 0
    public private(set) var outcomes: [String: Outcome] = [:]
    /// Devices set up before this look, which are not offered again.
    public private(set) var alreadySetUp: [Offer] = []
    /// Devices with a Modbus port nobody recognised: the box's page can set
    /// them up by hand.
    public private(set) var unrecognised = 0
    /// What follows the devices: turning on the plan, where there is one to
    /// turn on.
    public let plan: PlanSetupModel
    /// The home has a device that measures it whole.
    public private(set) var homeMeasured = false
    /// The device on offer measures the whole home: on for the first meter
    /// while the home has none.
    public var measuresHome = false
    /// What went wrong, in a sentence.
    public private(set) var message: String?
    /// What the device on offer read when it was tried.
    public private(set) var reading: String?

    /// How often the box is asked how its look goes, and how many times.
    public static let lookTick: Duration = .seconds(2)
    static let lookTicks = 150
    /// How many times a box that does not answer yet is asked to start.
    static let startTries = 20

    /// A refusal that passes by itself: no answer yet, or busy.
    static func passing(_ e: BoxAPIError) -> Bool {
        e.code == "E_NO_ANSWER" || e.code == "E_UNAVAILABLE" || e.status == 503
    }

    @ObservationIgnored private let box: any DeviceSetupBox
    @ObservationIgnored private let tick: @Sendable () async -> Void

    public init(box: any DeviceSetupBox, tick: @escaping @Sendable () async -> Void = { try? await Task.sleep(for: DeviceSetupModel.lookTick) }) {
        self.box = box
        self.tick = tick
        plan = PlanSetupModel(box: box, tick: tick)
    }

    public var current: Offer? { offers.indices.contains(index) ? offers[index] : nil }

    /// The offers added, in order.
    public var added: [Offer] {
        offers.filter { if case .added = outcomes[$0.id] { return true } else { return false } }
    }

    /// Asks the box to look, and waits for what it finds. Right after
    /// pairing the link to the box may still be coming up: a box that does
    /// not answer yet is asked again for a while.
    public func start() async {
        phase = .starting
        message = nil
        var tries = 0
        while true {
            do {
                _ = try await box.call(.post, "/api/discovery", body: nil)
                break
            } catch let e as BoxAPIError where Self.passing(e) && tries < Self.startTries {
                tries += 1
                await tick()
                guard !Task.isCancelled, phase == .starting else { return }
            } catch {
                fail(error, unknown: NodeWords.text("Your box can't look for devices yet. You can set them up on the box's page."))
                return
            }
        }
        phase = .looking
        for _ in 0..<Self.lookTicks {
            await tick()
            guard !Task.isCancelled, phase == .looking else { return }
            let look: JSON?
            do {
                look = try await box.call(.get, "/api/discovery", body: nil)
            } catch {
                // A box that drops out a moment is asked again.
                continue
            }
            switch look?["state"]?.string {
            case "done":
                await take(look)
                return
            case "failed":
                phase = .failed
                message = NodeWords.text("Your box could not look at the network. Try again.")
                return
            default:
                continue
            }
        }
        phase = .failed
        message = NodeWords.text("Your box took too long to look. Try again.")
    }

    private func take(_ look: JSON?) async {
        homeMeasured = look?["site_meter"]?.bool ?? false
        var fresh: [Offer] = []
        var before: [Offer] = []
        var nobody = 0
        for device in look?["devices"]?.array ?? [] {
            guard let suggestion = device["suggestion"], let driver = suggestion["driver"] else {
                if device["protocol"]?.string == "modbus" { nobody += 1 }
                continue
            }
            let ip = device["ip"]?.string ?? ""
            let offer = Offer(
                id: "\(ip):\(Int(device["port"]?.number ?? 0))",
                name: suggestion["name"]?.string ?? NodeWords.text("A device"),
                maker: suggestion["manufacturer"]?.string,
                model: Self.modelName(suggestion["model"]?.string),
                address: ip,
                reads: suggestion["capabilities"]?.array?.compactMap(\.string) ?? [],
                configured: suggestion["configured"]?.string,
                driver: driver
            )
            if offer.configured == nil { fresh.append(offer) } else { before.append(offer) }
        }
        offers = fresh
        alreadySetUp = before
        unrecognised = nobody
        index = 0
        outcomes = [:]
        if fresh.isEmpty { await plan.load() }
        show()
    }

    /// The device on offer is done with: the next one, or the end.
    private func goOn(_ offer: Offer, _ outcome: Outcome) async {
        if index + 1 == offers.count { await plan.load() }
        outcomes[offer.id] = outcome
        index += 1
        show()
    }

    /// The next offer, or the end.
    private func show() {
        reading = nil
        guard let current else {
            phase = .done
            return
        }
        measuresHome = !homeMeasured && current.canMeasureHome
        phase = .offering
    }

    /// Tries the device on offer and adds it once it reads.
    public func add() async {
        guard let offer = current, phase == .offering else { return }
        message = nil
        phase = .trying
        let tried: JSON?
        do {
            tried = try await box.call(.post, "/api/drivers/test", body: offer.driver)
        } catch {
            phase = .offering
            message = Self.words(error)
            return
        }
        guard tried?["ok"]?.bool == true else {
            phase = .offering
            message = NodeWords.format("%@ at %@ did not answer. Check that it is on and that Modbus TCP is turned on, then try again.", offer.name, offer.address)
            return
        }
        let read = Self.reading(tried)
        reading = read
        phase = .adding
        do {
            _ = try await box.call(.post, "/api/devices/add", body: .object([("driver", offer.driver), ("site_meter", .bool(measuresHome))]))
        } catch let e as BoxAPIError where e.status == 409 {
            // Set up meanwhile, by this phone or another: it is there.
        } catch {
            phase = .offering
            message = Self.words(error)
            return
        }
        if measuresHome { homeMeasured = true }
        await goOn(offer, .added(reading: read))
    }

    /// Leaves the device on offer out.
    public func skip() async {
        guard let offer = current, phase == .offering else { return }
        message = nil
        phase = .skipping
        await goOn(offer, .skipped)
    }

    /// What to say of an Add that did not go through. A Face ID the owner
    /// dismissed is no fault and has no sentence: the device stays on
    /// offer, and Add asks again.
    static func words(_ error: any Error) -> String? {
        if let refusal = error as? BoxAPIError, refusal.code == "E_NEEDS_STEP_UP", refusal.help.isEmpty { return nil }
        guard let help = (error as? HelpfulError)?.help, !help.isEmpty else { return NodeWords.text("That didn't work. Try again.") }
        return help
    }

    /// The end, with devices found and every one left out by the owner.
    public var leftAllOut: Bool {
        phase == .done && !offers.isEmpty && added.isEmpty && alreadySetUp.isEmpty
    }

    private func fail(_ error: any Error, unknown: String) {
        phase = .failed
        if let e = error as? BoxAPIError, e.status == 404 || e.code == "E_UNKNOWN_OP" {
            message = unknown
        } else {
            message = (error as? HelpfulError)?.help ?? NodeWords.text("That didn't work. Try again.")
        }
    }

    /// What a tried device read, in a few words: its first reading.
    static func reading(_ tried: JSON?) -> String? {
        for reading in tried?["readings"]?.array ?? [] {
            guard let watts = reading["raw_w"]?.number ?? reading["smoothed_w"]?.number else { continue }
            let what = switch reading["type"]?.string {
            case "pv": NodeWords.text("Solar")
            case "meter": NodeWords.text("Grid")
            case "battery": NodeWords.text("Battery")
            case "ev": NodeWords.text("Charger")
            default: NodeWords.text("Power")
            }
            let kw = abs(watts) / 1000
            // In the app's language, as the words are.
            let locale = Locale(identifier: AppWords.language == .sv ? "sv_SE" : "en_GB")
            let amount = kw.formatted(.number.precision(.fractionLength(kw < 10 ? 1 : 0)).locale(locale))
            return "\(what) \(amount) kW"
        }
        return nil
    }

    /// A model's name as its maker prints it. A driver that read only a type
    /// code hands over "0x0E0E": a register's value, not a name, and not
    /// for an owner to read.
    static func modelName(_ raw: String?) -> String? {
        guard let raw, !raw.isEmpty else { return nil }
        if raw.range(of: "^0[xX][0-9A-Fa-f]+$", options: .regularExpression) != nil { return nil }
        return raw
    }
}
