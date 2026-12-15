import Foundation
import Observation

/// Pairing, the first thing anyone sees. Two taps: scan, Face ID. Everything
/// that can fail does so before the passkey prompt.
@Observable
@MainActor
public final class PairModel {
    public enum Stage: Equatable, Sendable {
        case intro, scanning, enteringCode, pairing, demoing
    }

    public var stage: Stage = .intro
    /// A sentence, when something did not work.
    public private(set) var message: String?
    /// The scanned box is newer than this app: the screen offers the
    /// app's store beside the sentence.
    public private(set) var appBehind = false
    /// The box a link points at, by the same six characters the Box screen
    /// names a paired box by.
    public private(set) var offeredFingerprint: String?
    /// This phone already holds a key and a home: something local went
    /// missing, not a stranger arriving.
    public private(set) var known: StoredSite?
    public var boxAddress = "ftw.local:8080"
    /// A network the owner types for a box with none, when the iPhone does
    /// not share its own.
    public var wifiName = ""
    public var wifiPassword = ""
    /// The owner chose to type a network rather than share the iPhone's.
    public var typingNetwork = false
    public var code = ""
    public var password = ""
    public private(set) var needsPassword = false
    public private(set) var codeBusy = false
    /// The box found beside the phone is being readied, linked or paired.
    public private(set) var connectingNearby = false
    /// How the box just came online. The screen says so for a moment before
    /// the passkey is asked for, so the owner sees the network step end.
    public enum CameOnline: Equatable, Sendable { case wifi, cable }
    public private(set) var cameOnline: CameOnline?
    /// Boxes this phone has gone on with by itself: iOS's card is where the
    /// owner says yes, so the box it hands over connects at once. A box
    /// tried waits for the owner's Connect; one whose link dropped and came
    /// back goes on by itself again, a few times.
    private var triedNearby: [String: Int] = [:]
    private static let ownTries = 3

    /// Looks for a new box beside the phone, over Bluetooth.
    public let nearby: NearbyFinder

    @ObservationIgnored private unowned let app: AppModel
    @ObservationIgnored private var codeAttempt = 0
    /// How long a box that says it cannot reach FTW Cloud is asked again
    /// before that is said, and the pause between two asks. A box that has
    /// just got its network needs a moment before FTW Cloud hears it.
    @ObservationIgnored private let cloudPatience: Duration
    @ObservationIgnored private let cloudPause: @Sendable () async -> Void
    /// How long the screen says the box came online before it goes on.
    @ObservationIgnored private let onlineMoment: @Sendable () async -> Void

    public init(
        app: AppModel, nearby: NearbyFinder = NearbyFinder(radio: nil),
        cloudPatience: Duration = .seconds(75),
        cloudPause: @escaping @Sendable () async -> Void = { try? await Task.sleep(for: .seconds(3)) },
        onlineMoment: @escaping @Sendable () async -> Void = { try? await Task.sleep(for: .milliseconds(1800)) }
    ) {
        self.app = app
        self.nearby = nearby
        self.cloudPatience = cloudPatience
        self.cloudPause = cloudPause
        self.onlineMoment = onlineMoment
        if (try? app.vault.isEnrolled) == true { known = app.sites.all().first }
        if let link = app.offeredLink {
            do {
                offeredFingerprint = SiteList.fingerprint(try Enrollment.parse(scanned: link).boxStaticPublic)
            } catch {
                say(NodeWords.text("That link is not an FTW pairing code."))
            }
        }
    }

    /// Opening the saved home needs a key and a row, and no problem that
    /// says one of them is broken.
    public var canOpen: Bool { known != nil && app.connectHelp == nil }

    /// No box on this phone yet, and none being recovered: the screen says
    /// what FTW runs on and where to start.
    public var noBoxYet: Bool { known == nil && !app.recovering }

    /// Scanned with the camera or pasted: a deliberate act, so it pairs.
    /// An assistant's consent page goes where its link goes.
    public func pair(_ raw: String) async {
        await pair(raw, retry: NodeWords.text("That didn't work. Try scanning again."))
    }

    /// `retry` is the sentence for a failure with no words of its own: a
    /// link that was never scanned does not say to scan again.
    private func pair(_ raw: String, retry: String, newBox: Bool = false) async {
        if OfferLink(raw) != nil { return scannedOffer(raw) }
        stage = .pairing
        say(nil)
        do {
            let site = try await app.pairing.pair(scanned: raw)
            // The pairing screen says pairing accepts the FTW Cloud terms.
            CloudConsent.acceptByPairing(site.siteId)
            app.paired(site.siteId, newBox: newBox)
        } catch is PasskeyCancelled {
            // A dismissed sheet is not a fault and gets no error voice.
            stage = .intro
        } catch let e as HelpfulError {
            stage = .intro
            say(e.help, appBehind: (e as? EnrollmentError)?.updatesApp == true)
        } catch {
            stage = .intro
            say(retry)
        }
    }

    /// An assistant's consent QR in the pairing scanner, taken as its link:
    /// the home this phone opens shows the offer, or keeps it until it can
    /// open. With no home there is nothing to grant from.
    private func scannedOffer(_ raw: String) {
        stage = .intro
        let enrolled: Bool
        do {
            enrolled = try app.vault.isEnrolled
        } catch let e as HelpfulError {
            say(e.help)
            return
        } catch {
            // A store that cannot answer is not a phone without a home.
            say(NodeWords.text("That didn't work. Try scanning again."))
            return
        }
        guard enrolled, let home = app.sites.current() else {
            say(NodeWords.text("That is an assistant's QR code. Connect your box first, then scan it with the iPhone Camera."))
            return
        }
        app.offer(raw)
        if app.connectHelp == nil {
            app.paired(home.siteId)
        } else {
            say(NodeWords.text("The assistant's request opens once your home does."))
        }
    }

    /// Pair with the link that arrived, now that someone said so.
    public func acceptOffer() async {
        guard let link = app.offeredLink else { return }
        await pair(link)
    }

    /// The owner asked to discover a box: a phone with no home looks for a
    /// new box beside it, afresh each time. A phone that has a home, or a
    /// link in hand, has nothing to look for. Nothing looks before this.
    public func lookNearby() {
        guard noBoxYet, offeredFingerprint == nil else { return }
        say(nil)
        triedNearby = [:]
        nearby.lookAgain()
    }

    /// A look ended with no box. One that lost a box the owner had chosen
    /// says so; one that found none is the start again, with nothing said.
    public func lookEnded() {
        if nearby.lost { say(NearbyTrouble.unreachable.help) }
        nearby.stop()
    }

    /// The box found beside the phone hands over its pairing link, which
    /// then pairs as a scanned one does. A box with no way to the internet
    /// asks for a network first, and the screen offers one.
    public func connectNearby() async {
        guard !connectingNearby else { return }
        say(nil)
        connectingNearby = true
        defer { connectingNearby = false }
        do {
            guard try await nearby.ready() else {
                typingNetwork = typingNetwork || !nearby.canShare
                return
            }
            let link = try await linkOnceTheBoxReachesCloud()
            await pair(link, retry: NodeWords.text("That didn't work. Try again."), newBox: true)
        } catch let e as HelpfulError {
            say(e.help)
        } catch {
            say(NodeWords.text("That didn't work. Try again."))
        }
    }

    /// The found box's pairing link. A box that has just got its network
    /// says it cannot reach FTW Cloud for a moment yet, and that is nothing
    /// for its owner to do anything about: the box is asked again, quietly,
    /// while the screen says Connecting. Only a box that still cannot after
    /// `cloudPatience` is said to be offline.
    private func linkOnceTheBoxReachesCloud() async throws -> String {
        let clock = ContinuousClock()
        let end = clock.now + cloudPatience
        while true {
            do {
                return try await nearby.link()
            } catch NearbyTrouble.offline where clock.now < end && !Task.isCancelled {
                await cloudPause()
            }
        }
    }

    /// The box iOS's card handed over connects without another tap: the
    /// card's Set Up was the owner's yes. Each box goes on by itself once;
    /// after a failure it waits for Connect.
    public func connectFoundBox() async {
        guard noBoxYet, offeredFingerprint == nil, !connectingNearby,
              case .found(let box) = nearby.phase,
              triedNearby[box.id, default: 0] < Self.ownTries else { return }
        triedNearby[box.id, default: 0] += 1
        await connectNearby()
    }

    /// The found box went on by itself and stopped: Connect tries again.
    public func waitsForConnect(_ box: NearbyBox) -> Bool {
        !connectingNearby && cameOnline == nil && triedNearby[box.id, default: 0] > 0
    }

    /// Shares this iPhone's Wi-Fi with the box; once the box is online it
    /// pairs, as Connect does.
    public func shareWifi() async {
        say(nil)
        typingNetwork = false
        guard await nearby.share() else {
            say(nearby.networkTrouble?.help)
            if !nearby.canShare { typingNetwork = true }
            return
        }
        await onlineThenConnect(.wifi)
    }

    /// Waits for the box to come online through a cable; once it is, it
    /// pairs.
    public func useCable() async {
        say(nil)
        typingNetwork = false
        guard await nearby.cable() else {
            say(nearby.networkTrouble?.help)
            return
        }
        await onlineThenConnect(.cable)
    }

    /// The box came online: the screen says so for a moment, then the box
    /// connects, which is where the passkey is asked for.
    private func onlineThenConnect(_ how: CameOnline) async {
        cameOnline = how
        await onlineMoment()
        cameOnline = nil
        await connectNearby()
    }

    /// The owner stops waiting for the box and picks another way.
    public func stopWaiting() {
        say(nil)
        nearby.stopWaiting()
    }

    /// Gives the box the network the owner typed; once the box is online it
    /// pairs.
    public func joinTypedNetwork() async {
        say(nil)
        do {
            guard try await nearby.give(name: wifiName, password: wifiPassword) else {
                say(nearby.networkTrouble?.help)
                return
            }
            wifiPassword = ""
            await onlineThenConnect(.wifi)
        } catch let e as HelpfulError {
            say(e.help)
        } catch {
            say(NodeWords.text("That didn't work. Try again."))
        }
    }

    public func enterCode() {
        say(nil)
        stage = .enteringCode
    }

    public func connectCode(using local: LocalPairing = LocalPairing()) async {
        guard !codeBusy else { return }
        codeAttempt += 1
        let attempt = codeAttempt
        codeBusy = true
        defer {
            if attempt == codeAttempt {
                codeBusy = false
                password = ""
            }
        }
        say(nil)
        do {
            let link: String
            if (try? Enrollment.parse(scanned: code)) != nil {
                link = code
            } else {
                link = try await local.redeem(address: boxAddress, code: code, password: password)
            }
            guard attempt == codeAttempt, !Task.isCancelled else { return }
            codeBusy = false
            password = ""
            await pair(link)
        } catch {
            guard attempt == codeAttempt, !Task.isCancelled else { return }
            codeBusy = false
            password = ""
            needsPassword = (error as? LocalPairingError) == .password
            say((error as? HelpfulError)?.help ?? LocalPairingError.unreachable.help)
        }
    }

    public func declineOffer() {
        app.offeredLink = nil
        offeredFingerprint = nil
    }

    public func openKnown() {
        guard let known else { return }
        app.paired(known.siteId)
    }

    /// A picture was read and held no pairing code.
    public func noCodeFound() {
        stage = .intro
        say(NodeWords.text("There is no FTW pairing code in that picture. Try a closer screenshot of the QR."))
    }

    public func tryDemo() {
        stage = .demoing
        app.startDemo()
    }

    public func cancel() {
        codeAttempt += 1
        codeBusy = false
        password = ""
        wifiPassword = ""
        stage = .intro
        say(nil)
    }

    public func dismiss() {
        app.recovering = false
    }

    /// Every sentence goes through here, so the store's offer never
    /// outlives the sentence it belongs to.
    private func say(_ text: String?, appBehind behind: Bool = false) {
        message = text
        appBehind = behind
    }
}
