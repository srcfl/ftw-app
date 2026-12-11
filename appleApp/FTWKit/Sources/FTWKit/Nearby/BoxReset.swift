import Foundation
import Synchronization

/// Why a factory reset over Bluetooth did not happen. No screen shows
/// these: the reset is a tool for whoever tests a box, and its sentences go
/// to the log, in English.
public enum BoxResetTrouble: Error, HelpfulError, Equatable, Sendable {
    /// The demo, or a phone with no home, has no box to reset.
    case noBox
    /// Face ID or Touch ID did not confirm it, with the sentence that says so.
    case notConfirmed(String)
    /// This phone's key could not be read.
    case noKey
    /// Bluetooth cannot look, or the box is not beside the phone.
    case radio(NearbyTrouble)
    /// The box did not take this phone for an owner's.
    case denied
    /// The box could not reset itself, or its answer made no sense.
    case failed

    public var help: String {
        switch self {
        case .noBox: "There is no box to reset."
        case .notConfirmed(let sentence): sentence
        case .noKey: "This phone could not read its key for the box."
        case .radio(.off): "Bluetooth is off."
        case .radio(.notAllowed): "FTW may not use Bluetooth."
        case .radio: "The box was not found beside this phone."
        case .denied: "The box did not take this phone for its owner's."
        case .failed: "The box could not reset itself."
        }
    }
}

/// An owner's phone sends its box back to how it came, over Bluetooth. The
/// box forgets its home, and the phone that asked forgets it too.
///
/// It has no place on any screen (David, 11 December 2026: onboarding stays
/// clean, and a reset is ours to do behind the scenes for now). A debug
/// build runs it at launch with `-FTWFactoryReset YES`.
public enum BoxReset {
    /// How long the phone looks for its box before it says the box is not
    /// beside it.
    public static let patience: Duration = .seconds(12)
    /// The most the two asks may take once the box is found.
    static let exchange: Duration = .seconds(40)

    /// The name a box says over Bluetooth: the six characters the app names
    /// the box by, from its key.
    public static func name(ofBox boxKey: Bytes) -> String { "FTW-" + SiteList.fingerprint(boxKey) }

    /// Finds the box of this name beside the phone, asks for its number and
    /// answers with the proof. It returns once the box has said it is done.
    /// The radio's sightings stay open for the whole exchange, since the
    /// link to the box lives as long as they do.
    public static func send(
        radio: any NearbyRadio, boxName: String, deviceKey: Bytes, boxKey: Bytes, patience: Duration = patience
    ) async throws {
        let sightings = radio.sightings()
        let found = Flag()
        try await withThrowingTaskGroup(of: Void.self) { group in
            group.addTask {
                for await sighting in sightings {
                    switch sighting {
                    case .box(let box) where box.name == boxName:
                        found.raise()
                        try await converse(radio, box, deviceKey: deviceKey, boxKey: boxKey)
                        return
                    case .unavailable(let why):
                        throw BoxResetTrouble.radio(why)
                    case .box, .gone, .available:
                        continue
                    }
                }
                throw BoxResetTrouble.radio(.unreachable)
            }
            group.addTask {
                try await Task.sleep(for: patience)
                // Found in time: the exchange has its own, longer, limit.
                if found.raised { try await Task.sleep(for: exchange) }
                throw BoxResetTrouble.radio(.unreachable)
            }
            defer { group.cancelAll() }
            try await group.next()
        }
    }

    private static func converse(_ radio: any NearbyRadio, _ box: NearbyBox, deviceKey: Bytes, boxKey: Bytes) async throws {
        do {
            let nonce = try NearbyWire.nonce(in: try await radio.ask(box, request: NearbyWire.challengeAsk))
            let ask = try NearbyWire.resetAsk(deviceKey: Data(deviceKey), boxKey: Data(boxKey), nonce: nonce)
            try NearbyWire.resetDone(try await radio.ask(box, request: ask))
        } catch NearbyWire.Fault.refused(let reason) {
            throw reason == "denied" ? BoxResetTrouble.denied : BoxResetTrouble.failed
        } catch let trouble as NearbyTrouble {
            throw BoxResetTrouble.radio(trouble)
        } catch is CancellationError {
            throw BoxResetTrouble.radio(.unreachable)
        } catch {
            throw BoxResetTrouble.failed
        }
    }

    /// Raised once the box is found, read by the task that keeps time.
    private final class Flag: Sendable {
        private let value = Mutex(false)
        var raised: Bool { value.withLock { $0 } }
        func raise() { value.withLock { $0 = true } }
    }
}

extension AppModel {
    /// The open home's box, by the name it says over Bluetooth. Nil in the
    /// demo and without a home.
    public var boxNearbyName: String? {
        guard !isDemo, let id = site?.siteId, let stored = sites.get(id) else { return nil }
        return BoxReset.name(ofBox: stored.boxStaticKey.byteArray)
    }

    /// An owner sends the open home's box back to how it came, over
    /// Bluetooth, and this phone then forgets the home. It is the most a
    /// phone can ask of a box, so Face ID or Touch ID confirms it first.
    /// `radio` gives the radio that looks for the box of the name it is
    /// handed.
    public func factoryResetBox(
        radio: (String) -> any NearbyRadio, patience: Duration = BoxReset.patience
    ) async throws {
        guard !isDemo, let id = site?.siteId, let stored = sites.get(id) else { throw BoxResetTrouble.noBox }
        let outcome = await stepUp()
        guard outcome == .done else {
            throw BoxResetTrouble.notConfirmed(outcome.help ?? "Face ID did not confirm it.")
        }
        let device: Primitives.KeyPair
        do {
            var wrapping = try vault.silentWrappingKey()
            if wrapping == nil { wrapping = try await vault.unlockWrappingKey(passkeys) }
            guard let wrapping else { throw BoxResetTrouble.noKey }
            device = try vault.deviceKey(wrapping)
        } catch {
            throw BoxResetTrouble.noKey
        }
        let boxKey = stored.boxStaticKey.byteArray
        let name = BoxReset.name(ofBox: boxKey)
        try await BoxReset.send(radio: radio(name), boxName: name, deviceKey: device.secretKey, boxKey: boxKey, patience: patience)
        leave()
    }
}
