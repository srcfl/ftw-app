import Foundation
import Observation

/// A box seen over Bluetooth, by what it says of itself.
public struct NearbyBox: Equatable, Sendable, Identifiable {
    /// The radio's own name for it; nothing else reads it.
    public let id: String
    /// The box's own name, as on its label.
    public let name: String

    public init(id: String, name: String) {
        self.id = id
        self.name = name
    }
}

/// What the radio reports while it looks.
public enum NearbySighting: Equatable, Sendable {
    /// A new box in range.
    case box(NearbyBox)
    /// The box went out of range or stopped saying it is new.
    case gone(String)
    /// Bluetooth cannot look right now.
    case unavailable(NearbyTrouble)
}

/// Why Bluetooth cannot look, or why an ask got no link.
public enum NearbyTrouble: Error, HelpfulError, Equatable, Sendable {
    /// Bluetooth is switched off on the phone.
    case off
    /// The owner has not let FTW use Bluetooth.
    case notAllowed
    /// No Bluetooth here at all, as in a simulator.
    case unsupported
    /// The box did not answer in time, or the link to it dropped.
    case unreachable
    /// The box has an owner already.
    case owned
    /// The box could not make a link, or its answer made no sense.
    case failed

    public var help: String {
        let english = switch self {
        case .off: "Turn on Bluetooth to find a new box near you."
        case .notAllowed: "Allow Bluetooth for FTW in iPhone Settings to find a new box near you."
        case .unsupported: "This device has no Bluetooth to find a box with."
        case .unreachable: "The box did not answer. Stay close to it and try again."
        case .owned: "This box already has an owner. Use a pairing code from its page."
        case .failed: "The box could not pair right now. Try again, or use a pairing code from its page."
        }
        return NodeWords.text(english)
    }
}

/// Bluetooth, kept behind a protocol so the model and its tests need none.
public protocol NearbyRadio: Sendable {
    /// New boxes as they come into range, until the stream is dropped.
    func sightings() -> AsyncStream<NearbySighting>
    /// Carries one ask to the box and brings its whole reply back.
    func ask(_ box: NearbyBox, request: Data) async throws -> Data
}

/// Looks for a new box beside the phone and asks it for its pairing link.
/// It shows one box at a time: the first one found, until that one is gone.
@Observable
@MainActor
public final class NearbyFinder {
    public enum Phase: Equatable, Sendable {
        /// Not looking: no radio, or not asked to.
        case off
        case looking
        case found(NearbyBox)
        /// Asking the box for its link.
        case connecting(NearbyBox)
    }

    public private(set) var phase: Phase = .off
    /// Why Bluetooth cannot look, when it cannot.
    public private(set) var trouble: NearbyTrouble?

    @ObservationIgnored private let radio: (any NearbyRadio)?
    @ObservationIgnored private var search: Task<Void, Never>?

    public init(radio: (any NearbyRadio)?) { self.radio = radio }

    /// The box on show, found or being asked.
    public var box: NearbyBox? {
        switch phase {
        case .found(let box), .connecting(let box): box
        case .off, .looking: nil
        }
    }

    public func look() {
        guard let radio, search == nil else { return }
        phase = .looking
        trouble = nil
        search = Task { [weak self] in
            for await sighting in radio.sightings() {
                guard let self, !Task.isCancelled else { return }
                self.take(sighting)
            }
        }
    }

    public func stop() {
        search?.cancel()
        search = nil
        phase = .off
        trouble = nil
    }

    private func take(_ sighting: NearbySighting) {
        switch sighting {
        case .box(let box):
            trouble = nil
            // The first box stays on show; a second one waits its turn.
            if phase == .looking { phase = .found(box) }
        case .gone(let id):
            if case .found(let box) = phase, box.id == id { phase = .looking }
        case .unavailable(let why):
            trouble = why
            if case .connecting = phase { return }
            phase = .looking
        }
    }

    /// The found box's pairing link. The box stays on show afterwards, so a
    /// cancelled Face ID can ask again.
    public func link() async throws -> String {
        guard let radio, case .found(let box) = phase else { throw NearbyTrouble.unreachable }
        phase = .connecting(box)
        defer { if case .connecting(let now) = phase, now == box { phase = .found(box) } }
        let ask = NearbyWire.Ask()
        let reply: Data
        do {
            reply = try await radio.ask(box, request: ask.request)
        } catch let trouble as NearbyTrouble {
            throw trouble
        } catch {
            throw NearbyTrouble.unreachable
        }
        do {
            return try ask.open(reply)
        } catch NearbyWire.Fault.refused(let reason) {
            throw reason == "owned" ? NearbyTrouble.owned : NearbyTrouble.failed
        } catch {
            throw NearbyTrouble.failed
        }
    }
}
