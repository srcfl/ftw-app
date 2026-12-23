import Foundation
import Observation

/// What the home's setup asks the box. `SiteModel` answers through the box's
/// own API (`callBox`, which runs Face ID when the box asks for it); a test
/// answers by itself.
@MainActor
public protocol SetupBox: AnyObject {
    func call(_ method: APIMethod, _ path: String, body: JSON?) async throws -> JSON?
}

extension SiteModel: SetupBox {
    public func call(_ method: APIMethod, _ path: String, body: JSON?) async throws -> JSON? {
        try await callBox(method, path, body: body)
    }
}

/// What a home's owner has left to do before FTW shows and runs it: add its
/// devices, then turn on the plan. Pairing ends at the home, also for a new
/// box, which has no device yet. The app adds no device: the home says where
/// they are added, on the box's own page or by an assistant, and shows the
/// home once the box reads one.
///
/// The box says both (srcfl/ftw): `GET /api/drivers` names each device it
/// reads, `GET /api/devices` each one it has ever known, and
/// `/api/setup/plan` whether a plan waits to be turned on. Only an owner
/// can turn the plan on, so only an owner is asked for either.
@Observable
@MainActor
public final class HomeStartModel {
    /// How many devices the home has: those the box reads, or failing any,
    /// those it has known. Nil until the box has said.
    public private(set) var devices: Int?
    /// Turning on the plan, where there is one to turn on.
    public let plan: PlanSetupModel

    /// This phone is an owner's, in a real home: Settings says where a new
    /// device is added. The home says it too while `addsDevices`.
    public var pointsToBoxPage: Bool { owner() }
    /// The home has no device to show: its owner is told where to add the
    /// first. Only an owner's phone, in a real home, ever learns the count.
    public var addsDevices: Bool { devices == 0 }
    /// The home's battery waits for its plan.
    public var turnsOnPlan: Bool { (devices ?? 0) > 0 && plan.offered && !plan.isOn }

    @ObservationIgnored private let box: any SetupBox
    @ObservationIgnored private let owner: @MainActor () -> Bool

    /// `owner` says whether this phone may set the home up at all.
    public init(box: any SetupBox, owner: @escaping @MainActor () -> Bool, tick: @escaping @Sendable () async -> Void = { try? await Task.sleep(for: PlanSetupModel.tick) }) {
        self.box = box
        self.owner = owner
        plan = PlanSetupModel(box: box, tick: tick)
    }

    convenience init(site: SiteModel) {
        self.init(box: site, owner: { [weak site] in
            guard let site else { return false }
            return !site.isDemo && site.canConfigure && site.hasPassthrough
        })
    }

    /// Asks the box what it reads, and whether a plan waits. A box that
    /// does not answer leaves what is known as it is: the home never asks
    /// for devices on a guess.
    public func load() async {
        guard owner() else {
            devices = nil
            return
        }
        guard case .object(let read)? = try? await box.call(.get, "/api/drivers", body: nil) else { return }
        var known = read.count
        if known == 0 {
            // A driver that did not start is not among those the box reads,
            // yet its device is the home's. The box remembers each device
            // it has known: the home asks only when it has none of those
            // either.
            guard let seen = (try? await box.call(.get, "/api/devices", body: nil))?["devices"]?.array else { return }
            known = seen.count
        }
        devices = known
        if !read.isEmpty { await plan.load() }
    }
}
