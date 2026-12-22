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
    /// The link that arrived is for the home this phone already holds: the
    /// screen must not call it a different box.
    public private(set) var offersKnownBox = false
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
    /// The box just came on show: the screen says it was found, for a
    /// moment of its own, before it goes on.
    public private(set) var showingFound = false
    /// The box is online and its link is being fetched, the step the
    /// passkey follows.
    public private(set) var securing = false
    /// The phone is paired: the screen says so for a moment before the
    /// devices.
    public private(set) var justPaired = false
    /// iOS was asked once, by itself, to share this iPhone's Wi-Fi with a
    /// box that has no network; after a no it is the owner's to ask again.
    private var askedToShare = false
    /// The box has said for a while that it cannot reach FTW Cloud yet, and
    /// is still asked: the screen says what it waits for, and the owner may
    /// stop waiting.
    public private(set) var reachingCloud = false
    /// The box could not reach FTW Cloud on the network it has: the screen
    /// offers to give it another.
    public private(set) var cloudUnreachable = false
    /// The box could not see the network typed: it may be one that does
    /// not say its name, and the screen offers to try it as one.
    public private(set) var offersHidden = false
    /// A field of the typed network.
    public enum NetworkField: Equatable, Sendable { case name, password }
    /// The field the last try's fault is in, when it is in one: the cursor
    /// goes there.
    public private(set) var faultyField: NetworkField?
    /// Which try at the box is the owner's: one they stopped waiting for
    /// ends by itself and changes nothing.
    @ObservationIgnored private var attempt = 0

    /// Where the first setup is, one thing at a time. Each has its own
    /// headline on the screen, so no two steps read alike.
    public enum Chapter: Equatable, Sendable {
        /// Nothing looks: before Discover, or after a look with no box.
        case start
        /// A look is under way, or a chosen box is being reached.
        case looking
        /// The box came on show.
        case found
        /// The box has no network and the owner chooses how it gets one.
        case network
        /// A link arrived from outside, and waits for the owner's yes.
        case offer
        /// iOS asks whether to share this iPhone's Wi-Fi.
        case asking
        case joining(cable: Bool)
        case online(CameOnline)
        /// The link is fetched and the passkey made.
        case securing
        /// Paired.
        case connected
        /// It stopped: Connect tries again.
        case waiting
    }

    public var chapter: Chapter {
        if justPaired { return .connected }
        if stage == .pairing || securing { return .securing }
        if let cameOnline { return .online(cameOnline) }
        if offeredFingerprint != nil { return .offer }
        switch nearby.phase {
        case .off, .nothing: return .start
        case .looking: return .looking
        case .network: return .network
        case .joining: return nearby.asking ? .asking : .joining(cable: nearby.byCable)
        case .connecting: return .securing
        case .found(let box): return showingFound || connectingNearby || goesOn(box) ? .found : .waiting
        }
    }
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
    /// How long the box may say it cannot reach FTW Cloud before the screen
    /// says that is what it waits for.
    @ObservationIgnored private let cloudSlow: Duration
    /// How long the screen says the box was found, came online, and is
    /// paired, before it goes on: a success is seen, not passed by.
    @ObservationIgnored private let foundMoment: @Sendable () async -> Void
    @ObservationIgnored private let onlineMoment: @Sendable () async -> Void
    @ObservationIgnored private let pairedMoment: @Sendable () async -> Void

    public init(
        app: AppModel, nearby: NearbyFinder = NearbyFinder(radio: nil),
        cloudPatience: Duration = .seconds(75),
        cloudPause: @escaping @Sendable () async -> Void = { try? await Task.sleep(for: .seconds(3)) },
        // A box asked for its link waits some seconds for FTW Cloud itself
        // before it says it cannot reach it: one such answer is enough.
        cloudSlow: Duration = .seconds(6),
        // The mark draws itself for a second before the words come.
        foundMoment: @escaping @Sendable () async -> Void = { try? await Task.sleep(for: .milliseconds(2600)) },
        onlineMoment: @escaping @Sendable () async -> Void = { try? await Task.sleep(for: .milliseconds(1200)) },
        pairedMoment: @escaping @Sendable () async -> Void = { try? await Task.sleep(for: .milliseconds(1400)) }
    ) {
        self.app = app
        self.nearby = nearby
        self.cloudPatience = cloudPatience
        self.cloudPause = cloudPause
        self.cloudSlow = cloudSlow
        self.foundMoment = foundMoment
        self.onlineMoment = onlineMoment
        self.pairedMoment = pairedMoment
        if (try? app.vault.isEnrolled) == true { known = app.sites.all().first }
        if let link = app.offeredLink {
            do {
                let box = try Enrollment.parse(scanned: link).boxStaticPublic
                offeredFingerprint = SiteList.fingerprint(box)
                offersKnownBox = known?.siteId == SiteList.siteID(box)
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
    /// The same start is there for a home more, when the owner asks for it.
    public var noBoxYet: Bool { known == nil && !app.recovering || app.pairingAnother }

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
            if newBox {
                justPaired = true
                await pairedMoment()
            }
            app.paired(site.siteId)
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
        askedToShare = false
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
        if await pairOrNeedsNetwork() { await shareWifi() }
    }

    /// Readies the box and pairs with it. True for a box with no network
    /// that iOS can be asked to share this iPhone's Wi-Fi with: iOS asks at
    /// once, the first time, with no tap of ours before its own.
    private func pairOrNeedsNetwork() async -> Bool {
        attempt += 1
        let mine = attempt
        connectingNearby = true
        cloudUnreachable = false
        defer {
            if mine == attempt {
                connectingNearby = false
                securing = false
                reachingCloud = false
            }
        }
        do {
            let online = try await nearby.ready()
            guard mine == attempt else { return false }
            guard online else {
                if nearby.canShare, !askedToShare {
                    askedToShare = true
                    return true
                }
                typingNetwork = typingNetwork || !nearby.canShare
                return false
            }
            securing = true
            let link = try await linkOnceTheBoxReachesCloud(mine)
            guard mine == attempt else { return false }
            await pair(link, retry: NodeWords.text("That didn't work. Try again."), newBox: true)
        } catch {
            // A try the owner stopped waiting for says nothing.
            guard mine == attempt else { return false }
            cloudUnreachable = (error as? NearbyTrouble) == .offline
            say((error as? HelpfulError)?.help ?? NodeWords.text("That didn't work. Try again."))
        }
        return false
    }

    /// The found box's pairing link. A box that has just got its network
    /// says it cannot reach FTW Cloud for a moment yet, and that is nothing
    /// for its owner to do anything about: the box is asked again, quietly.
    /// After `cloudSlow` the screen says that is what it waits for, and the
    /// owner may stop. Only a box that still cannot after `cloudPatience` is
    /// said to be offline.
    private func linkOnceTheBoxReachesCloud(_ mine: Int) async throws -> String {
        let clock = ContinuousClock()
        let begun = clock.now
        let end = begun + cloudPatience
        while true {
            do {
                return try await nearby.link()
            } catch NearbyTrouble.offline where clock.now < end && !Task.isCancelled && mine == attempt {
                if clock.now - begun >= cloudSlow { reachingCloud = true }
                await cloudPause()
                guard mine == attempt else { throw CancellationError() }
            }
        }
    }

    /// The owner stops waiting for the box to reach FTW Cloud. The box stays
    /// on show; the ask on its way ends by itself and changes nothing.
    /// Nothing stops once the passkey is made: the box has its owner then.
    public func stopSecuring() {
        guard connectingNearby, stage != .pairing else { return }
        attempt += 1
        // Waited long enough to be told why: another network is offered.
        cloudUnreachable = reachingCloud
        connectingNearby = false
        securing = false
        reachingCloud = false
        nearby.letGo()
        say(nil)
    }

    /// The box is online but does not reach FTW Cloud: the owner gives it
    /// another network, as for a box with none.
    public func chooseAnotherNetwork() {
        guard chapter == .waiting else { return }
        say(nil)
        cloudUnreachable = false
        nearby.needNetwork()
        typingNetwork = !nearby.canShare
    }

    /// Where Back leads from here, when the owner can go back.
    public enum Back: Equatable, Sendable {
        /// From the typed network to the ways to give the box one.
        case choices
        /// To the start, where Discover looks again.
        case start
        /// From the typed code to the camera.
        case scan
        /// Out of pairing one more home, to the one that is open.
        case home
    }

    /// Back is offered where the owner chooses and nothing is under way:
    /// the camera and the typed code, the network step, a box that stopped,
    /// and a look Bluetooth cannot make. What is under way has Cancel, or is
    /// over in a moment.
    public var back: Back? {
        if stage == .scanning { return .start }
        if stage == .enteringCode { return .scan }
        return switch chapter {
        case .start: app.pairingAnother ? .home : nil
        case .network: typingNetwork && nearby.canShare ? .choices : .start
        case .waiting: .start
        case .looking: nearby.trouble != nil ? .start : nil
        default: nil
        }
    }

    public func goBack() {
        switch back {
        case .choices:
            say(nil)
            faultyField = nil
            offersHidden = false
            typingNetwork = false
        case .start:
            startOver()
        case .scan:
            scan()
        case .home:
            app.pairingAnother = false
        case nil:
            break
        }
    }

    /// The start again: nothing looks, nothing typed is kept, and Discover
    /// looks afresh.
    private func startOver() {
        attempt += 1
        stage = .intro
        say(nil)
        typingNetwork = false
        wifiName = ""
        wifiPassword = ""
        faultyField = nil
        offersHidden = false
        cloudUnreachable = false
        connectingNearby = false
        securing = false
        reachingCloud = false
        nearby.stop()
    }

    /// The box iOS's card handed over connects without another tap: the
    /// card's Set Up was the owner's yes. Each box goes on by itself once;
    /// after a failure it waits for Connect.
    public func connectFoundBox() async {
        guard noBoxYet, offeredFingerprint == nil, !connectingNearby, !showingFound,
              case .found(let box) = nearby.phase,
              triedNearby[box.id, default: 0] < Self.ownTries else { return }
        triedNearby[box.id, default: 0] += 1
        if triedNearby[box.id] == 1 {
            // Found: said for a moment of its own.
            showingFound = true
            await foundMoment()
            showingFound = false
            guard nearby.phase == .found(box) else { return }
        }
        await connectNearby()
    }

    /// The box was just found and is about to go on by itself
    /// (`connectFoundBox`): between the two there is a frame or more, and
    /// Connect must not show in it only to go again.
    private func goesOn(_ box: NearbyBox) -> Bool {
        noBoxYet && offeredFingerprint == nil && !justPaired && triedNearby[box.id] == nil
    }

    /// The found box went on by itself and stopped: Connect tries again.
    public func waitsForConnect(_ box: NearbyBox) -> Bool {
        !connectingNearby && !showingFound && !justPaired && cameOnline == nil && triedNearby[box.id, default: 0] > 0
    }

    /// Shares this iPhone's Wi-Fi with the box; once the box is online it
    /// pairs, as Connect does.
    public func shareWifi() async {
        say(nil)
        typingNetwork = false
        faultyField = nil
        offersHidden = false
        guard await nearby.share() else {
            // A share the owner turned down, or one this iPhone cannot
            // make, is no fault: the other ways are on the screen, and
            // nothing is said in an error's voice.
            if let trouble = nearby.networkTrouble, trouble != .declined, trouble != .unavailable { say(trouble.help) }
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
        faultyField = nil
        offersHidden = false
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
    /// pairs. The name goes without the spaces around it, and the password
    /// as it was typed, before iOS made dashes and curly quotes of it. A
    /// name the box cannot see is tried once more with its apostrophes the
    /// other way, since the two look alike. `hidden` is a network that does
    /// not say its name.
    public func joinTypedNetwork(hidden: Bool = false) async {
        say(nil)
        faultyField = nil
        offersHidden = false
        let name = NearbyNetwork.tidied(wifiName)
        let password = NearbyNetwork.plain(wifiPassword)
        wifiName = name
        wifiPassword = password
        do {
            var joined = try await nearby.give(name: name, password: password, hidden: hidden)
            if !joined, nearby.networkTrouble == .notFound, let other = NearbyNetwork.otherSpelling(name),
               (try? NearbyNetwork.bytes(name: other, password: password)) != nil {
                joined = try await nearby.give(name: other, password: password, hidden: hidden)
                if joined { wifiName = other }
            }
            guard joined else {
                let trouble = nearby.networkTrouble
                say(trouble?.help)
                offersHidden = trouble == .notFound && !hidden
                // A password the network refused is the one thing to mend;
                // a network not seen has more than one way on.
                faultyField = trouble == .password ? .password : nil
                return
            }
            wifiPassword = ""
            await onlineThenConnect(.wifi)
        } catch NearbyNetwork.Trouble.name {
            faultyField = .name
            say(NearbyNetwork.Trouble.name.help)
        } catch NearbyNetwork.Trouble.password {
            faultyField = .password
            say(NearbyNetwork.isPlain(password)
                ? NearbyNetwork.Trouble.password.help
                : NodeWords.text("A Wi-Fi password has only plain letters, digits and signs: no å, ä, ö or emoji."))
        } catch let e as HelpfulError {
            say(e.help)
        } catch {
            say(NodeWords.text("That didn't work. Try again."))
        }
    }

    /// The typed network can be sent: it has a name.
    public var canJoinTyped: Bool { !NearbyNetwork.tidied(wifiName).isEmpty }

    /// The way in for a box that is already set up: its QR through the
    /// camera. From the typed code this is the way back, and ends a code on
    /// its way.
    public func scan() {
        codeAttempt += 1
        codeBusy = false
        password = ""
        needsPassword = false
        say(nil)
        stage = .scanning
    }

    public func enterCode() {
        say(nil)
        stage = .enteringCode
    }

    /// What was typed or pasted says where the box is: a whole pairing link,
    /// or a code copied from the box's page with its address. The address
    /// is then not asked for.
    public var codeHasAddress: Bool {
        let typed = code.trimmingCharacters(in: .whitespacesAndNewlines)
        if (try? Enrollment.parse(scanned: typed)) != nil { return true }
        guard let link = URLComponents(string: typed) else { return false }
        return link.scheme != nil && link.fragment?.isEmpty == false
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
        offersKnownBox = false
    }

    public func openKnown() {
        guard let known else { return }
        app.paired(known.siteId)
    }

    /// A picture was read and held no pairing code. The camera and the
    /// other ways stay where they are.
    public func noCodeFound() {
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
