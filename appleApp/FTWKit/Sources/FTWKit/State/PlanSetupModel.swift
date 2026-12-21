import Foundation
import Observation

/// "Turn on the plan": the end of a home's first setup, when the box has a
/// battery it can control. Until then the box only measures.
///
/// The owner gives what no device can say: the price area, the main fuse and
/// how much the battery holds. The box does the rest (srcfl/ftw,
/// `/api/setup/plan`): it saves them, waits for its meter, turns control on
/// and restarts. The phone asks how it goes.
@Observable
@MainActor
public final class PlanSetupModel {
    /// A price area; `code` is empty for a home outside them all.
    public struct Area: Hashable, Sendable {
        public let code: String
        let country: String
        let place: String

        /// "SE3 · Stockholm", or "Finland" where the country is one area.
        public var label: String {
            if code.isEmpty { return NodeWords.text("Not in the list") }
            return place.isEmpty ? country : "\(code) · \(place)"
        }
    }

    /// A main fuse as the network contract names it.
    public struct Fuse: Hashable, Sendable {
        public let amps: Int
        public let phases: Int

        public var label: String { NodeWords.format(phases == 3 ? "%@ A, 3 phases" : "%@ A, 1 phase", "\(amps)") }
    }

    /// A battery FTW can control. `size` is what the owner typed, in kWh.
    public struct Battery: Identifiable, Sendable {
        public let id: String
        public let name: String
        public var size: String

        var wh: Double? {
            let kWh = Double(size.trimmingCharacters(in: .whitespaces).replacingOccurrences(of: ",", with: "."))
            return kWh.map { $0 * 1_000 }.flatMap { (500...1_000_000).contains($0) ? $0 : nil }
        }
    }

    /// The fuses homes have, by phases.
    public static let fuses = [3, 1].map { phases in [16, 20, 25, 35, 50, 63].map { Fuse(amps: $0, phases: phases) } }

    /// The home has something to plan, and its plan is not on.
    public private(set) var offered = false
    public private(set) var turningOn = false
    public private(set) var isOn = false
    /// What went wrong, in a sentence.
    public private(set) var message: String?

    /// The areas of the phone's country, then every other.
    public private(set) var areas: [[Area]] = []
    public var area: Area?
    public var fuse: Fuse?
    public var batteries: [Battery] = []

    /// Every answer is given.
    public var ready: Bool { area != nil && fuse != nil && !batteries.isEmpty && batteries.allSatisfy { $0.wh != nil } }

    /// How often the box is asked while a plan is being turned on.
    public static let tick: Duration = .seconds(2)
    /// The meter's 90 s, a restart and some air, at `tick`.
    static let ticks = 90

    @ObservationIgnored private let box: any SetupBox
    @ObservationIgnored private let tick: @Sendable () async -> Void
    @ObservationIgnored private let country: String

    /// `country` is the phone's, which comes first among the price areas.
    init(box: any SetupBox, tick: @escaping @Sendable () async -> Void, country: String? = nil) {
        self.box = box
        self.tick = tick
        self.country = country ?? Locale.current.region.flatMap { Locale(identifier: "en_GB").localizedString(forRegionCode: $0.identifier) } ?? ""
    }

    /// Asks the box whether there is a plan to turn on. A box that cannot
    /// say has none to offer at first, and the setup ends as it did before.
    /// Asked again, the newest answer counts: a plan turned on elsewhere is
    /// no longer offered. A box that does not answer leaves the offer as it
    /// was.
    func load() async {
        guard let now = try? await box.call(.get, "/api/setup/plan", body: nil) else { return }
        guard ["off", "failed"].contains(now["state"]?.string), now["site_meter"]?.bool == true,
              let found = now["devices"]?.array, !found.isEmpty
        else {
            offered = false
            return
        }
        guard let zones = try? await box.call(.get, "/api/prices/zones", body: nil) else { return }
        let all = (zones["zones"]?.array ?? []).map { zone in
            let name = (zone["name"]?.string ?? "").components(separatedBy: " — ")
            return Area(code: zone["code"]?.string ?? "", country: zone["country"]?.string ?? "", place: name.count > 1 ? name[1] : "")
        }
        let home = all.filter { $0.country == country }
        areas = [home, all.filter { $0.country != country } + [Area(code: "", country: "", place: "")]].filter { !$0.isEmpty }
        // What an earlier try saved is not asked again. A country that is
        // one area is chosen; of several, the owner chooses.
        area = all.first { $0.code == now["price_zone"]?.string } ?? (home.count == 1 ? home[0] : nil)
        if let amps = now["fuse_a"]?.number, amps > 0 { fuse = Fuse(amps: Int(amps), phases: Int(now["phases"]?.number ?? 3)) }
        batteries = found.map {
            let kWh = ($0["capacity_wh"]?.number ?? 0) / 1_000
            return Battery(id: $0["driver"]?.string ?? "", name: $0["name"]?.string ?? "", size: kWh > 0 ? "\(kWh)".replacingOccurrences(of: ".0", with: "", options: [.anchored, .backwards]) : "")
        }
        offered = true
    }

    /// Gives the box the answers and waits until the plan is on.
    public func turnOn() async {
        guard ready, !turningOn, let area, let fuse else { return }
        message = nil
        turningOn = true
        defer { turningOn = false }
        do {
            _ = try await box.call(.post, "/api/setup/plan", body: .object([
                ("price_zone", .string(area.code)),
                ("fuse_a", .number(Double(fuse.amps))),
                ("phases", .number(Double(fuse.phases))),
                ("batteries", .object(batteries.map { ($0.id, .number($0.wh ?? 0)) })),
                ("confirmed", .bool(true)),
            ]))
        } catch {
            message = Self.words(error)
            return
        }
        for _ in 0..<Self.ticks {
            await tick()
            // The box restarts on the way, so one that does not answer is
            // asked again.
            switch (try? await box.call(.get, "/api/setup/plan", body: nil))?["state"]?.string {
            case "on":
                isOn = true
                return
            case "failed":
                message = NodeWords.text("The box could not read your meter, so it only measures for now. Try again.")
                return
            default:
                continue
            }
        }
        message = NodeWords.text("Your box took too long. Try again.")
    }

    /// What to say of a plan that could not be turned on. A Face ID the
    /// owner dismissed is no fault and has no sentence: the answers stay,
    /// and the button asks again.
    static func words(_ error: any Error) -> String? {
        if let refusal = error as? BoxAPIError, refusal.code == "E_NEEDS_STEP_UP", refusal.help.isEmpty { return nil }
        guard let help = (error as? HelpfulError)?.help, !help.isEmpty else { return NodeWords.text("That didn't work. Try again.") }
        return help
    }
}
