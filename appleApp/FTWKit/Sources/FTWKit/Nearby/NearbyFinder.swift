import Foundation
import FTWShared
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
    /// The owner closed iOS's card for a box without choosing one.
    case dismissed
    /// iOS's card is up and looks for the box itself, for as long as it
    /// takes the owner: the look does not run out behind it.
    case picking
    /// The owner chose a box on iOS's card; the link to it is being made,
    /// or made again after it dropped.
    case chosen
    /// iOS's card could not set the box up: no link to it held.
    case failed
    /// The owner answered iOS's question about sharing the Wi-Fi. iOS takes
    /// some seconds more to say what the answer was.
    case answered
}

/// How sharing this iPhone's Wi-Fi with a box went.
public enum WifiShare: Equatable, Sendable {
    /// iOS gives the box the network, now or as soon as it can.
    case shared
    /// The owner said no.
    case declined
    /// Not on this iPhone: iOS older than 26.2, an Apple Account or an
    /// iPhone outside the EU, or a box not set up through iOS's card.
    case unavailable
}

/// Why a box is not online after it was given a network.
public enum NetworkTrouble: Error, HelpfulError, Equatable, Sendable {
    /// The network refused the password.
    case password
    /// The box sees no network by that name.
    case notFound
    /// The box joined but got no address.
    case address
    /// The box could not join, for a reason it did not know.
    case failed
    /// The box did not come online in time.
    case slow
    /// iOS said the Wi-Fi was shared, but the box never heard of a network.
    case notReceived
    /// The box did not come online through a cable in time.
    case noCable
    /// The owner did not share the iPhone's Wi-Fi.
    case declined
    /// This iPhone cannot share its Wi-Fi here.
    case unavailable

    /// The box's word for a join that went wrong; nil for one under way or
    /// done.
    init?(box word: String?) {
        switch word {
        case "password": self = .password
        case "notfound": self = .notFound
        case "address": self = .address
        case "failed": self = .failed
        default: return nil
        }
    }

    public var help: String {
        let english = switch self {
        case .password: "The network said no to that password. Check it and try again."
        case .notFound: "The box can't see that network. Move it closer to the router, or choose another network."
        case .address: "The box joined the network but got no address. Check the router and try again."
        case .failed: "The box could not join that network. Try again."
        case .slow: "The box is not online yet. Check the network and try again."
        case .notReceived: "The box did not get the network. Share it again, or choose a network and type its password."
        case .noCable: "The box is not online through the cable yet. Check that the cable goes to the router, then try again."
        case .declined: "Wi-Fi was not shared. Share it, or choose a network and type its password."
        case .unavailable: "This iPhone can't share its Wi-Fi here. Choose a network and type its password."
        }
        return NodeWords.text(english)
    }
}

extension NearbyNetwork.Trouble: HelpfulError {
    public var help: String {
        switch self {
        case .name: NodeWords.text("Type the network's name.")
        case .password: NodeWords.text("A Wi-Fi password is 8 to 63 characters.")
        }
    }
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
    /// The box cannot reach FTW Cloud, which the phone pairs through.
    case offline

    public var help: String {
        let english = switch self {
        case .off: "Turn on Bluetooth to find a new box near you."
        case .notAllowed: "Allow Bluetooth for FTW in iPhone Settings to find a new box near you."
        case .unsupported: "This device has no Bluetooth to find a box with."
        case .unreachable: "The box did not answer. Stay close to it and try again."
        case .owned: "This box already has an owner."
        case .failed: "The box could not pair right now. Try again."
        case .offline: "The box can't reach FTW Cloud. Check that it is online, then try again."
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
    /// What the box says of itself now.
    func info(_ box: NearbyBox) async throws -> NearbyWire.Info
    /// Writes a network for the box to join (`NearbyNetwork.bytes`).
    func give(_ box: NearbyBox, network: Data) async throws
    /// Asks iOS to share this iPhone's Wi-Fi with the box.
    func shareWifi(_ box: NearbyBox) async -> WifiShare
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
        /// The box has no way to the internet: it needs a network first.
        case network(NearbyBox)
        /// The box is joining the network it was given.
        case joining(NearbyBox)
        /// Asking the box for its link.
        case connecting(NearbyBox)
    }

    public private(set) var phase: Phase = .off
    /// The owner chose a box on iOS's card and the phone is reaching it:
    /// the screen says so, not that it still looks for one.
    public private(set) var reaching = false
    /// iOS is asking the owner whether to share this iPhone's Wi-Fi: the
    /// box is not joining anything yet.
    public private(set) var asking = false
    /// The owner has answered that question, and iOS has not said what the
    /// answer was: it takes some five seconds, for a yes and for a no. The
    /// screen neither asks again nor says that the box is joining.
    public private(set) var answered = false
    /// The look ended because a box the owner chose could not be reached:
    /// iOS's card could not set it up, or its link dropped and did not
    /// come back. The screen says so; a look with no box at all says nothing.
    public private(set) var lost = false
    /// Why Bluetooth cannot look, when it cannot.
    public private(set) var trouble: NearbyTrouble?
    /// Why the last network did not get the box online.
    public private(set) var networkTrouble: NetworkTrouble?
    /// iOS can share this iPhone's Wi-Fi with the box; false once it said it
    /// cannot.
    public private(set) var canShare = true
    /// The box waits for a network cable rather than Wi-Fi.
    public private(set) var byCable = false

    /// How long a look goes on before the screen says no box was found.
    public static let patience: Duration = .seconds(8)
    /// How often, and how many times, the box is read while it joins a
    /// network: a minute in all, longer than NetworkManager tries.
    public static let joinLook: Duration = .milliseconds(700)
    static let joinLooks = 110
    /// A shared network reaches the box within seconds; a box that has not
    /// started to join after this many looks (about 20 s) never got it.
    static let firstWordLooks = 28
    /// However slowly the box answers, waiting for Wi-Fi ends after this.
    public static let joinWait: Duration = .seconds(75)
    /// A cable may take the owner a while to find: three minutes.
    static let cableLooks = 260
    static let cableWait: Duration = .seconds(180)

    @ObservationIgnored private let radio: (any NearbyRadio)?
    /// Returns when a look has gone on long enough. A test ends it by hand.
    @ObservationIgnored private let patience: @Sendable () async -> Void
    /// Returns when the box is due to be read again while it joins.
    @ObservationIgnored private let joinLook: @Sendable () async -> Void
    @ObservationIgnored private var search: Task<Void, Never>?
    @ObservationIgnored private var waiting: Task<Void, Never>?
    /// How long the box may take to come online on a network it was given.
    @ObservationIgnored private let joinWait: Duration
    /// The ask on its way to the box. One the owner stopped waiting for
    /// still ends before the next is sent: the box takes one at a time.
    @ObservationIgnored private var asked: Task<Void, Never>?
    /// Which ask the phase belongs to: one that ends late leaves the next
    /// one's phase alone.
    @ObservationIgnored private var asks = 0
    /// The owner stopped waiting while the box was joining a network: the
    /// box goes on with it, and takes no other until that ends.
    @ObservationIgnored private var leftJoining = false
    /// The box is online, on a network that leads nowhere, and gets another:
    /// being online says nothing until it has said it is joining.
    @ObservationIgnored private var switching = false
    /// How many times a box still joining the last network is read before
    /// it is given the next: longer than the box tries (90 s).
    static let settleLooks = 140

    public init(
        radio: (any NearbyRadio)?,
        patience: @escaping @Sendable () async -> Void = { try? await Task.sleep(for: NearbyFinder.patience) },
        joinLook: @escaping @Sendable () async -> Void = { try? await Task.sleep(for: NearbyFinder.joinLook) },
        joinWait: Duration = NearbyFinder.joinWait
    ) {
        self.radio = radio
        self.patience = patience
        self.joinLook = joinLook
        self.joinWait = joinWait
    }

    /// The box on show, found or being asked.
    public var box: NearbyBox? {
        switch phase {
        case .found(let box), .network(let box), .joining(let box), .connecting(let box): box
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
        reaching = false
        asking = false
        lost = false
        trouble = nil
        networkTrouble = nil
        leftJoining = false
        switching = false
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
        // Bluetooth coming on is no news of the box: it is still reached.
        if sighting != .chosen, sighting != .available { reaching = false }
        switch sighting {
        case .failed:
            guard phase == .looking || phase == .nothing else { return }
            waiting?.cancel()
            waiting = nil
            lost = true
            phase = .nothing
        case .answered:
            if asking { answered = true }
        case .chosen:
            // Reaching a box just set up takes a moment or two; twice a
            // look's patience, then the screen offers to look again.
            guard phase == .looking || phase == .nothing else { return }
            reaching = true
            phase = .looking
            waiting?.cancel()
            waiting = Task { [weak self, patience] in
                await patience()
                await patience()
                guard let self, !Task.isCancelled, self.phase == .looking, self.trouble == nil else { return }
                self.reaching = false
                self.lost = true
                self.phase = .nothing
            }
        case .box(let box):
            trouble = nil
            lost = false
            // The first box stays on show; a second one waits its turn.
            guard phase == .looking || phase == .nothing else { return }
            waiting?.cancel()
            waiting = nil
            phase = .found(box)
        case .gone(let id):
            switch phase {
            case .found(let box), .network(let box):
                if box.id == id { lookOn() }
            default:
                break
            }
        case .dismissed:
            guard phase == .looking || phase == .nothing else { return }
            waiting?.cancel()
            waiting = nil
            phase = .nothing
        case .picking:
            guard phase == .looking || phase == .nothing else { return }
            waiting?.cancel()
            waiting = nil
            phase = .looking
        case .available:
            trouble = nil
            if reaching { return }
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
        asks += 1
        let mine = asks
        defer { if mine == asks, case .connecting(let now) = phase, now == box { phase = .found(box) } }
        // An ask the owner stopped waiting for ends first.
        await asked?.value
        guard mine == asks, phase == .connecting(box) else { throw NearbyTrouble.unreachable }
        let ask = NearbyWire.Ask()
        let sent = Task { try await radio.ask(box, request: ask.request) }
        asked = Task { _ = try? await sent.value }
        let reply: Data
        do {
            reply = try await sent.value
        } catch let trouble as NearbyTrouble {
            throw trouble
        } catch {
            throw NearbyTrouble.unreachable
        }
        do {
            return try ask.open(reply)
        } catch NearbyWire.Fault.refused(let reason) {
            switch reason {
            case "owned": throw NearbyTrouble.owned
            case "offline": throw NearbyTrouble.offline
            default: throw NearbyTrouble.failed
            }
        } catch {
            throw NearbyTrouble.failed
        }
    }

    /// The owner stopped waiting for the box's link: the box is on show
    /// again. The ask on its way ends by itself.
    public func letGo() {
        guard case .connecting(let box) = phase else { return }
        asks += 1
        phase = .found(box)
    }

    /// The box is online on a network that does not reach FTW Cloud: it
    /// gets another, as a box with none does.
    public func needNetwork() {
        guard case .found(let box) = phase else { return }
        networkTrouble = nil
        switching = true
        phase = .network(box)
    }

    /// Reads the box on show. One with a way out is ready to pair; one
    /// without needs a network first, and the phase says so.
    public func ready() async throws -> Bool {
        guard let radio, let box = box(in: phase) else { throw NearbyTrouble.unreachable }
        let info: NearbyWire.Info
        do {
            info = try await radio.info(box)
        } catch {
            throw NearbyTrouble.unreachable
        }
        guard info.isNew else { throw NearbyTrouble.owned }
        phase = info.isOnline ? .found(box) : .network(box)
        return info.isOnline
    }

    /// Shares this iPhone's Wi-Fi with the box; true once the box is online.
    public func share() async -> Bool {
        guard let radio, case .network(let box) = phase else { return false }
        networkTrouble = nil
        // The screen says the box is joining from the tap on. iOS takes two
        // or three seconds after the owner's yes to say the network is
        // shared, and the Share button must not come back for that moment.
        phase = .joining(box)
        // The join the owner stopped waiting for got the box online: there
        // is nothing to ask iOS for.
        let online = await settled(box)
        guard phase == .joining(box) else { return false }
        if online {
            phase = .found(box)
            return true
        }
        asking = true
        answered = false
        let answer = await radio.shareWifi(box)
        asking = false
        answered = false
        // The owner may have gone back while iOS asked.
        guard phase == .joining(box) else { return false }
        switch answer {
        case .shared:
            return await joined(box, given: false)
        case .declined:
            networkTrouble = .declined
            phase = .network(box)
            return false
        case .unavailable:
            canShare = false
            networkTrouble = .unavailable
            phase = .network(box)
            return false
        }
    }

    /// Gives the box a network its owner typed; true once the box is online.
    /// The password goes to the box and nowhere else.
    /// `hidden` is a network that does not say its name: the box asks for it.
    public func give(name: String, password: String, hidden: Bool = false) async throws -> Bool {
        guard let radio, case .network(let box) = phase else { return false }
        networkTrouble = nil
        let network = try NearbyNetwork.bytes(name: name, password: password, hidden: hidden)
        phase = .joining(box)
        _ = await settled(box)
        guard phase == .joining(box) else { return false }
        do {
            try await radio.give(box, network: network)
        } catch {
            if case .joining = phase { phase = .network(box) }
            throw NearbyTrouble.unreachable
        }
        // The owner may have stopped waiting while the box took it.
        guard phase == .joining(box) else { return false }
        return await joined(box, given: true)
    }

    /// Waits for the box to come online through a cable the owner plugs
    /// in; true once it is.
    public func cable() async -> Bool {
        guard case .network(let box) = phase else { return false }
        networkTrouble = nil
        byCable = true
        defer { byCable = false }
        return await joined(box, given: false, cable: true)
    }

    /// Stops waiting for the box: the owner chooses another way. A box that
    /// is joining a network goes on with it.
    public func stopWaiting() {
        guard case .joining(let box) = phase else { return }
        leftJoining = !byCable
        phase = .network(box)
    }

    /// A box still joining the network it was given before takes no other
    /// until that ends, so the next waits for it. Only after the owner
    /// stopped waiting for a join; otherwise nothing is read. True when
    /// that join brought the box online after all.
    private func settled(_ box: NearbyBox) async -> Bool {
        guard let radio, leftJoining else { return false }
        leftJoining = false
        for _ in 0..<Self.settleLooks {
            guard let info = try? await radio.info(box) else { return false }
            if info.wifi != "joining" { return info.isOnline }
            await joinLook()
            guard !Task.isCancelled, phase == .joining(box) else { return false }
        }
        return false
    }

    /// Reads the box while it joins, until it is online, says why not, or
    /// the time is up. A network iOS shares reaches the box a moment later,
    /// so an old word from an earlier try counts only once the box has said
    /// it is joining again. A cable has no words, only online or not.
    private func joined(_ box: NearbyBox, given: Bool, cable: Bool = false) async -> Bool {
        guard let radio else { return false }
        phase = .joining(box)
        var joining = given
        // A box that was online already is on its old network until it
        // says it is joining the one iOS shares.
        let old = switching && !given && !cable
        // Each read may take its full patience on a weak link, so the looks
        // alone do not bound the wait: the clock does too.
        let clock = ContinuousClock()
        let end = clock.now + (cable ? Self.cableWait : joinWait)
        for look in 1...(cable ? Self.cableLooks : Self.joinLooks) {
            await joinLook()
            guard !Task.isCancelled, phase == .joining(box) else { return false }
            // The time may be up, as after a while in the background: the
            // box is read once more before anything is said of it.
            let late = clock.now >= end
            if let info = try? await radio.info(box) {
                if !cable, info.wifi == "joining" {
                    joining = true
                } else if info.isOnline, !old || joining || look >= Self.firstWordLooks {
                    switching = false
                    phase = .found(box)
                    return true
                } else if !cable {
                    if joining, let why = NetworkTrouble(box: info.wifi) {
                        networkTrouble = why
                        phase = .network(box)
                        return false
                    }
                    if !joining, look >= Self.firstWordLooks {
                        networkTrouble = .notReceived
                        phase = .network(box)
                        return false
                    }
                }
            }
            if late { break }
        }
        guard phase == .joining(box) else { return false }
        networkTrouble = cable ? .noCable : .slow
        phase = .network(box)
        return false
    }

    private func box(in phase: Phase) -> NearbyBox? {
        switch phase {
        case .found(let box), .network(let box): box
        default: nil
        }
    }
}
