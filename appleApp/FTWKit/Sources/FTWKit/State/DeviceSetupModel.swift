import Foundation
import Network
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
/// shows what it read, and adds it (`/api/devices/add`). When the scan
/// recognises nothing, the phone asks the box for the same catalog its own
/// page uses (`/api/drivers/catalog`) and sends back a Modbus block built
/// the way the box's discovery does. The phone keeps no driver list of its own.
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
        /// The owner is adding a device the scan did not recognise.
        case choosing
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
        /// The owner picked it from the catalog. The scan did not.
        public let byHand: Bool
        /// The catalog id, when `byHand`, so a miss can say what to check.
        let handID: String?

        /// It can measure the whole home: a meter.
        public var canMeasureHome: Bool { reads.contains("meter") }

        init(id: String, name: String, maker: String?, model: String?, address: String, reads: [String], configured: String?, driver: JSON, byHand: Bool = false, handID: String? = nil) {
            self.id = id
            self.name = name
            self.maker = maker
            self.model = model
            self.address = address
            self.reads = reads
            self.configured = configured
            self.driver = driver
            self.byHand = byHand
            self.handID = handID
        }
    }

    /// A Modbus device the scan saw and no driver recognised.
    public struct UnknownDevice: Equatable, Identifiable, Sendable {
        public var id: String { "\(ip):\(port)" }
        public let ip: String
        public let port: Int
    }

    /// One Modbus driver from the box's catalog, as the owner picks it.
    public struct DriverChoice: Equatable, Identifiable, Sendable {
        /// The catalog id: `huawei`, `solis`.
        public let catalogID: String
        public let name: String
        public let maker: String?
        /// What the box's page says to turn on, when it says something.
        public let setupHint: String?
        public let reads: [String]
        public let path: String
        let readOnly: Bool
        let version: String
        let unit: Int
        let defaultPort: Int
        let mqtt: Bool
        let savedName: String

        public var id: String { path }
        /// Inverter and battery, the ones a home is set up around.
        public var hybrid: Bool { reads.contains("pv") && reads.contains("battery") }
        /// FTW reads it and does not steer it.
        public var readsOnly: Bool { readOnly }
    }

    /// What to tell the owner about the device they picked.
    public struct HandNote: Equatable, Sendable {
        public let lines: [String]
        /// A second port worth one tap, when this device is known to use one.
        public let otherPort: Int?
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
    /// Modbus devices the scan saw and no driver recognised.
    public private(set) var unknown: [UnknownDevice] = []
    /// How many of those there are.
    public var unrecognised: Int { unknown.count }

    /// Modbus drivers the box can add by hand.
    public private(set) var catalog: [DriverChoice] = []
    /// The catalog is on its way.
    public private(set) var catalogLoading = false
    /// The driver the owner picked, while they fill in where it is.
    public private(set) var chosen: DriverChoice?
    /// The address they are typing. A scanned device can fill it in.
    public var address = ""
    /// The Modbus port, as typed. Empty until a driver or a scan sets it.
    public var portText = ""
    /// The Modbus unit ID, as typed.
    public var unitText = ""
    /// The box's own page, always with a port, only ever a home address.
    public let page: String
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
    /// A port the scan reported for the address now in the field. 0 when the owner typed the address.
    @ObservationIgnored private var pinnedPort = 0

    /// `pageHint` is the box address kept at pairing, such as `10.0.0.2:8080`.
    /// A hint that is not on the home network is ignored.
    public init(box: any DeviceSetupBox, pageHint: String? = nil, tick: @escaping @Sendable () async -> Void = { try? await Task.sleep(for: DeviceSetupModel.lookTick) }) {
        self.box = box
        self.tick = tick
        page = Self.page(of: pageHint)
        plan = PlanSetupModel(box: box, tick: tick)
    }

    /// This run's look has given its answer. The list by hand is there at
    /// once, beside a look that still runs and after one that failed: until
    /// the look has answered, Back from the list looks again.
    public private(set) var lookEnded = false
    /// Back, from the list, returns to a look that has no answer yet.
    public var backLooksAgain: Bool { phase == .choosing && chosen == nil && !lookEnded }
    /// Counts the looks, so that one left for the list and started again
    /// does not go on asking beside the new one.
    @ObservationIgnored private var looks = 0
    /// Where the box reads a device now, as `host:port`. A device named by
    /// hand at one of these is said to be there already: many inverters and
    /// loggers take one caller at a time, so a try would hang on the one FTW
    /// holds and end in words about the box, not the device.
    @ObservationIgnored private var readNow: Set<String> = []

    /// The scan recognised nothing, so the owner is not done until they add one or leave.
    public var nothingKnown: Bool {
        offers.isEmpty && alreadySetUp.isEmpty && added.isEmpty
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
        chosen = nil
        lookEnded = false
        looks += 1
        let mine = looks
        var tries = 0
        while true {
            do {
                _ = try await box.call(.post, "/api/discovery", body: nil)
                // The owner may have gone to the list by hand meanwhile.
                guard mine == looks, phase == .starting else { return }
                break
            } catch let e as BoxAPIError where Self.passing(e) && tries < Self.startTries {
                tries += 1
                await tick()
                guard !Task.isCancelled, mine == looks, phase == .starting else { return }
            } catch {
                guard mine == looks, phase == .starting else { return }
                fail(error, unknown: NodeWords.text("Your box can't look for devices yet."))
                return
            }
        }
        phase = .looking
        for _ in 0..<Self.lookTicks {
            await tick()
            guard !Task.isCancelled, mine == looks, phase == .looking else { return }
            let look: JSON?
            do {
                look = try await box.call(.get, "/api/discovery", body: nil)
            } catch {
                // A box that drops out a moment is asked again.
                continue
            }
            guard mine == looks, phase == .looking else { return }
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
        lookEnded = true
        homeMeasured = look?["site_meter"]?.bool ?? false
        var fresh: [Offer] = []
        var before: [Offer] = []
        var seen: [UnknownDevice] = []
        for device in look?["devices"]?.array ?? [] {
            guard let suggestion = device["suggestion"], let driver = suggestion["driver"] else {
                if device["protocol"]?.string == "modbus", let ip = device["ip"]?.string, !ip.isEmpty {
                    let port = Int(device["port"]?.number ?? 502)
                    seen.append(UnknownDevice(ip: ip, port: port == 0 ? 502 : port))
                }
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
        unknown = seen
        index = 0
        outcomes = [:]
        if fresh.isEmpty { await plan.load() }
        show()
    }

    /// The device on offer is done with: the next one, or the end.
    private func goOn(_ offer: Offer, _ outcome: Outcome) async {
        if index + 1 == offers.count { await plan.load() }
        outcomes[offer.id] = outcome
        if case .added = outcome { know(offer.address) }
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
            message = Self.noAnswer(offer)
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

    // MARK: adding a device the scan did not know

    /// Asks the box for its catalog and opens the form. Huawei and Solis come
    /// first. It is there at once, beside a look that still runs and after
    /// one that failed: nobody waits for a look to name a device they know.
    /// The look is left then, and Back from the list looks again. A new box
    /// restarts once right after it is paired, to take the home's time
    /// zone: a box that does not answer yet is asked again for a while, as
    /// a look asks it.
    public func beginManual() async {
        guard [.starting, .looking, .failed, .done, .choosing].contains(phase) else { return }
        phase = .choosing
        message = nil
        chosen = nil
        if address.isEmpty, let first = unknown.first { use(first) }
        guard catalog.isEmpty, !catalogLoading else {
            if !catalogLoading { await loadReadNow() }
            return
        }
        catalogLoading = true
        defer { catalogLoading = false }
        var tries = 0
        while true {
            do {
                catalog = Self.readCatalog(try await box.call(.get, "/api/drivers/catalog", body: nil))
                await loadReadNow()
                return
            } catch let e as BoxAPIError where Self.passing(e) && tries < Self.startTries {
                tries += 1
                await tick()
                guard !Task.isCancelled, phase == .choosing, chosen == nil else { return }
            } catch {
                message = Self.words(error)
                return
            }
        }
    }

    /// Asks the box where it reads a device now: each device it has known
    /// (`GET /api/devices`) whose driver still runs (`GET /api/drivers`). A
    /// box that cannot say leaves what was known as it is.
    private func loadReadNow() async {
        guard case .object(let running)? = try? await box.call(.get, "/api/drivers", body: nil), !running.isEmpty,
              let known = (try? await box.call(.get, "/api/devices", body: nil))?["devices"]?.array
        else { return }
        let names = Set(running.map(\.0))
        readNow = Set(known.compactMap { device in
            guard let name = device["driver_name"]?.string, names.contains(name) else { return nil }
            return Self.place(ofEndpoint: device["endpoint"]?.string ?? "")
        })
    }

    /// `host:port` of an endpoint such as `modbus://192.168.1.50:502`.
    static func place(ofEndpoint endpoint: String) -> String? {
        guard let cut = endpoint.range(of: "://") else { return nil }
        let rest = endpoint[cut.upperBound...].prefix { $0 != "/" }
        return rest.isEmpty ? nil : rest.replacingOccurrences(of: "[", with: "").replacingOccurrences(of: "]", with: "").lowercased()
    }

    /// Puts a scanned address into the form, and the port the scan saw.
    public func use(_ device: UnknownDevice) {
        address = device.ip
        pinnedPort = device.port
        portText = "\(device.port)"
    }

    /// A device was added at `address`: it no longer counts among those that
    /// answered and were not known, and the next one's form starts without it.
    private func know(_ address: String) {
        unknown.removeAll { $0.ip == address }
        guard let typed = Self.homeAddress(self.address), typed.host == address else { return }
        self.address = ""
        pinnedPort = 0
    }

    /// The owner is typing the address. A scanned address keeps its port.
    public func editAddress(_ raw: String) {
        address = raw
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if let found = unknown.first(where: { $0.ip == trimmed }) {
            pinnedPort = found.port
            portText = "\(found.port)"
        } else {
            pinnedPort = 0
        }
    }

    /// The driver to try. Its port and unit fill the fields, unless the scan already named a port.
    public func pick(_ choice: DriverChoice) {
        chosen = choice
        message = nil
        portText = pinnedPort > 0 ? "\(pinnedPort)" : "\(choice.defaultPort)"
        unitText = "\(choice.unit)"
    }

    /// One tap to the other port a device is known to answer on.
    public func usePort(_ port: Int) {
        portText = "\(port)"
        pinnedPort = 0
    }

    /// The catalog, filtered and ordered: the hybrids an electrician asks for, then the rest.
    public func matching(_ query: String) -> [DriverChoice] {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines)
        return catalog.filter { choice in
            q.isEmpty || choice.name.localizedStandardContains(q) || (choice.maker ?? "").localizedStandardContains(q) || choice.catalogID.localizedStandardContains(q)
        }.sorted { lhs, rhs in
            let rank = Self.rank(lhs) - Self.rank(rhs)
            if rank != 0 { return rank < 0 }
            return lhs.name.localizedCaseInsensitiveCompare(rhs.name) == .orderedAscending
        }
    }

    /// What to say about the device on the form.
    public func note(for choice: DriverChoice) -> HandNote { Self.note(choice.catalogID) }

    /// Back one step: from a try to the form, from the form to the list, from the list to the summary.
    public func back() {
        message = nil
        reading = nil
        if phase == .offering, let offer = current, offer.byHand, outcomes[offer.id] == nil {
            offers.removeAll { $0.id == offer.id && $0.byHand }
            index = offers.count
            phase = .choosing
            return
        }
        if phase == .choosing, chosen != nil {
            chosen = nil
            return
        }
        if phase == .choosing { phase = .done }
    }

    /// Builds the device and puts it on offer. Add then tries it.
    public func confirmManual() -> Bool {
        guard let choice = chosen, phase == .choosing || phase == .offering else { return false }
        guard let parsed = Self.homeAddress(address) else {
            message = NodeWords.text("Enter an address on the home network, such as 192.168.1.50.")
            return false
        }
        if let written = parsed.port { portText = "\(written)" }
        let port = parsed.port ?? Int(portText.trimmingCharacters(in: .whitespacesAndNewlines)) ?? (pinnedPort > 0 ? pinnedPort : choice.defaultPort)
        guard (1...65535).contains(port) else {
            message = NodeWords.text("Port is a whole number from 1 to 65535. 502 is usual.")
            return false
        }
        let unit = Int(unitText.trimmingCharacters(in: .whitespacesAndNewlines)) ?? choice.unit
        guard (0...247).contains(unit) else {
            message = NodeWords.text("Unit ID is a whole number from 0 to 247. 1 is usual.")
            return false
        }
        // A device FTW reads already is not tried again: it is there.
        let place = "\(parsed.host):\(port)"
        if readNow.contains(place) || alreadySetUp.contains(where: { $0.id == place }) || added.contains(where: { $0.id == place }) {
            message = NodeWords.text("FTW already reads a device at this address.")
            return false
        }
        message = nil
        offers.removeAll { $0.byHand && outcomes[$0.id] == nil }
        let offer = Offer(
            id: place, name: choice.name, maker: choice.maker, model: nil, address: parsed.host,
            reads: choice.reads, configured: nil, driver: Self.driverBlock(choice, host: parsed.host, port: port, unit: unit),
            byHand: true, handID: choice.catalogID
        )
        offers.append(offer)
        index = offers.count - 1
        measuresHome = !homeMeasured && offer.canMeasureHome
        reading = nil
        phase = .offering
        return true
    }

    /// The box's page. `hint` is what pairing stored. Anything that is not on the home network becomes `http://ftw.local:8080`.
    static func page(of hint: String?) -> String {
        let fallback = "http://ftw.local:8080"
        var raw = (hint ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if raw.isEmpty || raw.contains("@") { return fallback }
        let lower = raw.lowercased()
        if lower.hasPrefix("http://") { raw.removeFirst(7) }
        else if lower.hasPrefix("https://") { raw.removeFirst(8) }
        else if lower.contains("://") { return fallback }
        if let cut = raw.firstIndex(where: { $0 == "/" || $0 == "?" || $0 == "#" }) { raw = String(raw[..<cut]) }
        raw = raw.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard let (host, port) = hostPort(raw), localName(host), (1...65535).contains(port) else { return fallback }
        return "http://\(host.contains(":") ? "[\(host)]" : host):\(port)"
    }

    /// An address the box will accept for a device: a private or link-local IP, and a port if one was typed after it.
    static func homeAddress(_ raw: String) -> (host: String, port: Int?)? {
        var text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if text.isEmpty || text.contains(where: \.isWhitespace) { return nil }
        var written: Int?
        if text.hasPrefix("[") {
            guard let end = text.firstIndex(of: "]") else { return nil }
            var host = String(text[text.index(after: text.startIndex)..<end])
            if let zone = host.firstIndex(of: "%") { host = String(host[..<zone]) }
            let rest = text[text.index(after: end)...]
            if !rest.isEmpty {
                guard rest.hasPrefix(":"), let port = Int(rest.dropFirst()), (1...65535).contains(port) else { return nil }
                written = port
            }
            guard isDeviceIP(host) else { return nil }
            return (host.lowercased(), written)
        }
        if let colon = text.lastIndex(of: ":"), text.firstIndex(of: ":") == colon {
            let tail = text[text.index(after: colon)...]
            if !tail.isEmpty, tail.allSatisfy(\.isNumber), let port = Int(tail), (1...65535).contains(port) {
                written = port
                text = String(text[..<colon])
            }
        }
        guard isDeviceIP(text) else { return nil }
        return (canonical(text), written)
    }

    /// Modbus drivers from `GET /api/drivers/catalog`, Huawei and Solis first when the list is sorted later.
    static func readCatalog(_ reply: JSON?) -> [DriverChoice] {
        var seen = Set<String>()
        var out: [DriverChoice] = []
        for entry in reply?["entries"]?.array ?? [] {
            let protocols = entry["protocols"]?.array?.compactMap(\.string) ?? []
            guard protocols.contains("modbus") else { continue }
            let path = entry["path"]?.string ?? ""
            guard !path.isEmpty, seen.insert(path).inserted else { continue }
            let filename = entry["filename"]?.string ?? ""
            let catalogID = entry["id"]?.string ?? ""
            let saved = catalogID.isEmpty ? String(filename.dropLast(filename.hasSuffix(".lua") ? 4 : 0)) : catalogID
            let defaults = entry["connection_defaults"]
            out.append(DriverChoice(
                catalogID: catalogID.isEmpty ? saved : catalogID,
                name: entry["name"]?.string.flatMap { $0.isEmpty ? nil : $0 } ?? (saved.isEmpty ? "device" : saved),
                maker: entry["manufacturer"]?.string.flatMap { $0.isEmpty ? nil : $0 },
                setupHint: Self.tailored(catalogID.isEmpty ? saved : catalogID) ? nil : entry["setup_hint"]?.string.flatMap { $0.isEmpty ? nil : $0 },
                reads: entry["capabilities"]?.array?.compactMap(\.string) ?? [],
                path: path,
                readOnly: entry["read_only"]?.bool ?? false,
                version: entry["version"]?.string ?? "",
                unit: intValue(defaults?["unit_id"]) ?? 1,
                defaultPort: intValue(defaults?["port"]) ?? 502,
                mqtt: protocols.contains("mqtt"),
                savedName: saved.isEmpty ? "device" : saved
            ))
        }
        return out
    }

    /// The Modbus block `POST /api/devices/add` accepts, built as the box's discovery builds one.
    static func driverBlock(_ choice: DriverChoice, host: String, port: Int, unit: Int) -> JSON {
        var caps: [(String, JSON)] = [("modbus", .object([("host", .string(host)), ("port", .number(Double(port))), ("unit_id", .number(Double(unit)))]))]
        if choice.mqtt {
            caps.append(("mqtt", .object([("host", .string(host)), ("port", .number(1883))])))
        }
        var fields: [(String, JSON)] = [
            ("name", .string(choice.savedName)), ("lua", .string(choice.path)), ("capabilities", .object(caps)),
        ]
        if choice.catalogID == "goodwe", versionAtLeast(choice.version, "1.0.2") {
            fields.append(("config", .object([("profile", .string("community-v1"))])))
        }
        if choice.readOnly, choice.reads.contains("battery") {
            fields.append(("battery_telemetry_only", .bool(true)))
        }
        return .object(fields)
    }

    /// Huawei and Solis get the words an electrician needs. Everyone else gets the short form.
    static func note(_ catalogID: String) -> HandNote {
        switch catalogID {
        case "huawei":
            return HandNote(lines: [
                NodeWords.text("Huawei SUN2000 and its LUNA2000 battery are read through the Smart Dongle on the home Wi-Fi."),
                NodeWords.text("In the FusionSolar app, open the dongle and set Modbus TCP to Enable (unrestricted)."),
                NodeWords.text("The address is the dongle's address on the home Wi-Fi."),
                NodeWords.text("Port 502 is usual. If it does not answer, try 6607. Unit ID is 1."),
            ], otherPort: 6607)
        case "solis", "solis_string":
            return HandNote(lines: [
                NodeWords.text("A Solis inverter is read through its Wi-Fi or LAN logger, plugged into the inverter."),
                NodeWords.text("Connect the logger's network cable to the router. It answers on port 502. Unit ID is 1."),
            ], otherPort: nil)
        default:
            return HandNote(lines: [
                NodeWords.text("The address is the device on the home network. Port 502 and unit ID 1 are usual. Modbus TCP has to be on at the device."),
            ], otherPort: nil)
        }
    }

    static func tailored(_ catalogID: String) -> Bool {
        catalogID == "huawei" || catalogID == "solis" || catalogID == "solis_string"
    }

    private static func noAnswer(_ offer: Offer) -> String {
        guard offer.byHand else {
            return NodeWords.format("%@ at %@ did not answer. Check that it is on and that Modbus TCP is turned on, then try again.", offer.name, offer.address)
        }
        switch offer.handID {
        case "huawei":
            return NodeWords.format("The Huawei dongle at %@ did not answer. In the FusionSolar app, set Modbus TCP on the dongle to Enable (unrestricted). Try port 502, then 6607. Unit ID is 1.", offer.address)
        case "solis", "solis_string":
            return NodeWords.format("The Solis logger at %@ did not answer. Plug its network cable into the router and check that the logger is on. Port 502, unit ID 1.", offer.address)
        default:
            return NodeWords.format("%@ at %@ did not answer. Check that it is on and that Modbus TCP is turned on, then try again.", offer.name, offer.address)
        }
    }

    /// Huawei and Solis first, then other inverter-and-battery devices, then the rest.
    private static func rank(_ choice: DriverChoice) -> Int {
        if choice.catalogID == "huawei" || choice.catalogID == "solis" || choice.catalogID == "solis_string" { return 0 }
        if choice.hybrid { return 1 }
        return 2
    }

    private static func hostPort(_ raw: String) -> (String, Int)? {
        if raw.hasPrefix("[") {
            guard let end = raw.firstIndex(of: "]") else { return nil }
            var host = String(raw[raw.index(after: raw.startIndex)..<end])
            if let zone = host.firstIndex(of: "%") { host = String(host[..<zone]) }
            let rest = raw[raw.index(after: end)...]
            if rest.isEmpty { return (host.lowercased(), 8080) }
            guard rest.hasPrefix(":"), let port = Int(rest.dropFirst()) else { return nil }
            return (host.lowercased(), port)
        }
        if let colon = raw.lastIndex(of: ":"), raw.firstIndex(of: ":") == colon, raw[raw.index(after: colon)...].allSatisfy(\.isNumber) {
            let host = String(raw[..<colon])
            guard let port = Int(raw[raw.index(after: colon)...]), !host.isEmpty else { return nil }
            return (host.lowercased(), port)
        }
        var host = raw
        if let zone = host.firstIndex(of: "%") { host = String(host[..<zone]) }
        return host.isEmpty ? nil : (host.lowercased(), 8080)
    }

    /// A name the phone may open: the home's own names, and a private or link-local address.
    private static func localName(_ host: String) -> Bool {
        if host == "localhost" || host.hasSuffix(".local") || host.hasSuffix(".localhost") || host.hasSuffix(".home.arpa") { return true }
        return isDeviceIP(host)
    }

    /// A private, loopback or link-local address. A name is not one: the box refuses it.
    private static func isDeviceIP(_ host: String) -> Bool {
        if let v4 = ipv4(host) {
            let b = v4
            return b[0] == 10 || b[0] == 127 || (b[0] == 172 && (16...31).contains(b[1])) || (b[0] == 192 && b[1] == 168) || (b[0] == 169 && b[1] == 254)
        }
        let bare = host.split(separator: "%").first.map(String.init) ?? host
        guard let v6 = IPv6Address(bare) else { return false }
        let b = Array(v6.rawValue)
        let loop = v6 == .loopback
        return loop || (b[0] & 0xfe) == 0xfc || (b[0] == 0xfe && (b[1] & 0xc0) == 0x80)
    }

    private static func canonical(_ host: String) -> String {
        if let v4 = ipv4(host) { return v4.map(String.init).joined(separator: ".") }
        return host.lowercased().split(separator: "%").first.map(String.init) ?? host.lowercased()
    }

    /// Four decimal octets, 0 to 255, without a leading zero.
    private static func ipv4(_ host: String) -> [Int]? {
        let parts = host.split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count == 4 else { return nil }
        var out: [Int] = []
        for part in parts {
            if part.isEmpty || part.count > 3 || part.contains(where: { !$0.isNumber }) || (part.count > 1 && part.first == "0") { return nil }
            guard let n = Int(part), n <= 255 else { return nil }
            out.append(n)
        }
        return out
    }

    private static func intValue(_ json: JSON?) -> Int? {
        if let n = json?.number, n.rounded() == n { return Int(n) }
        if let s = json?.string, let n = Int(s) { return n }
        return nil
    }

    /// The first three numbers of a version, compared with the catalog's Goodwe rule.
    private static func versionAtLeast(_ version: String, _ minimum: String) -> Bool {
        func three(_ s: String) -> [Int]? {
            let parts = s.split(separator: ".")
            guard parts.count >= 3 else { return nil }
            var out: [Int] = []
            for part in parts.prefix(3) {
                let digits = part.prefix { $0.isNumber }
                guard !digits.isEmpty, let n = Int(digits) else { return nil }
                out.append(n)
            }
            return out
        }
        guard let got = three(version), let want = three(minimum) else { return false }
        for i in 0..<3 where got[i] != want[i] { return got[i] > want[i] }
        return true
    }
}
