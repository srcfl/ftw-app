import Foundation
import Observation

/// What a home's owner has left to do before FTW shows and runs it: add its
/// devices, then turn on the plan. Pairing ends at the home, also for a new
/// box, which has no device yet: the home asks for them, and Settings has
/// the same one way in whenever a device is new.
///
/// The box says both (srcfl/ftw): `GET /api/drivers` names each device it
/// reads, `GET /api/devices` each one it has ever known, and
/// `/api/setup/plan` whether a plan waits to be turned on. Only an owner
/// can add a device or turn the plan on, so only an owner is offered either.
@Observable
@MainActor
public final class HomeStartModel {
    /// How many devices the home has: those the box reads, or failing any,
    /// those it has known. Nil until the box has said.
    public private(set) var devices: Int?
    /// Turning on the plan, where there is one to turn on.
    public let plan: PlanSetupModel

    /// This phone may add a device to this home: an owner's, and a real
    /// home. Settings offers it on this alone; the home also needs
    /// `addsDevices`.
    public var offersDevices: Bool { owner() }
    /// The home has no device to show: the owner adds the first.
    public var addsDevices: Bool { devices == 0 }
    /// The home's battery waits for its plan.
    public var turnsOnPlan: Bool { (devices ?? 0) > 0 && plan.offered && !plan.isOn }

    @ObservationIgnored private let box: any DeviceSetupBox
    @ObservationIgnored private let owner: @MainActor () -> Bool

    /// `owner` says whether this phone may set the home up at all.
    public init(box: any DeviceSetupBox, owner: @escaping @MainActor () -> Bool, tick: @escaping @Sendable () async -> Void = { try? await Task.sleep(for: DeviceSetupModel.lookTick) }) {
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
