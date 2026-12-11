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
    /// Bluetooth can look, at the start or again after it could not.
    case available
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
        case .owned: "This box already has an owner."
        case .failed: "The box could not pair right now. Try again."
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
///
/// A look that sees no box for a while says so, and the owner may look
/// again. The radio keeps listening meanwhile, so a box that turns up late
/// still comes on show by itself.
@Observable
@MainActor
public final class NearbyFinder {
    public enum Phase: Equatable, Sendable {
        /// Not looking: no radio, or not asked to.
        case off
        case looking
        /// Looked for a while and saw no box.
        case nothing
        case found(NearbyBox)
        /// Asking the box for its link.
        case connecting(NearbyBox)
    }

    public private(set) var phase: Phase = .off
    /// Why Bluetooth cannot look, when it cannot.
    public private(set) var trouble: NearbyTrouble?

    /// How long a look goes on before the screen says no box was found.
    public static let patience: Duration = .seconds(8)

    @ObservationIgnored private let radio: (any NearbyRadio)?
    /// Returns when a look has gone on long enough. A test ends it by hand.
    @ObservationIgnored private let patience: @Sendable () async -> Void
    @ObservationIgnored private var search: Task<Void, Never>?
    @ObservationIgnored private var waiting: Task<Void, Never>?

    public init(
        radio: (any NearbyRadio)?,
        patience: @escaping @Sendable () async -> Void = { try? await Task.sleep(for: NearbyFinder.patience) }
    ) {
        self.radio = radio
        self.patience = patience
    }

    /// The box on show, found or being asked.
    public var box: NearbyBox? {
        switch phase {
        case .found(let box), .connecting(let box): box
        case .off, .looking, .nothing: nil
        }
    }

    public func look() {
        guard let radio, search == nil else { return }
        trouble = nil
        search = Task { [weak self] in
            for await sighting in radio.sightings() {
                guard let self, !Task.isCancelled else { return }
                self.take(sighting)
            }
        }
        lookOn()
    }

    /// Starts over, as the owner asked: what the radio heard is forgotten,
    /// so a box it passed by is heard afresh.
    public func lookAgain() {
        guard radio != nil else { return }
        stop()
        look()
    }

    public func stop() {
        search?.cancel()
        search = nil
        waiting?.cancel()
        waiting = nil
        phase = .off
        trouble = nil
    }

    /// Looking, for as long as patience lasts.
    private func lookOn() {
        phase = .looking
        waiting?.cancel()
        waiting = Task { [weak self, patience] in
            await patience()
            // Bluetooth that cannot look has its own sentence.
            guard let self, !Task.isCancelled, self.phase == .looking, self.trouble == nil else { return }
            self.phase = .nothing
        }
    }

    private func take(_ sighting: NearbySighting) {
        switch sighting {
        case .box(let box):
            trouble = nil
            // The first box stays on show; a second one waits its turn.
            guard phase == .looking || phase == .nothing else { return }
            waiting?.cancel()
            waiting = nil
            phase = .found(box)
        case .gone(let id):
            if case .found(let box) = phase, box.id == id { lookOn() }
        case .available:
            trouble = nil
            if phase == .looking || phase == .nothing { lookOn() }
        case .unavailable(let why):
            trouble = why
            if case .connecting = phase { return }
            waiting?.cancel()
            waiting = nil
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
