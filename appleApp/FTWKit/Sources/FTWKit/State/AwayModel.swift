import Foundation
import Observation

/// Whether the house is lived in or stands empty, as the plan should expect
/// it: Home, or Away with a return time or with no end (srcfl/ftw-app#374,
/// srcfl/ftw#2552). Away changes the consumption the plan expects, for each
/// quarter up to the return, and nothing else: no heating, no car.
///
/// The box holds the choice. `GET /api/loadmodel` says `profile` and
/// `away_until_ms`, and `POST /api/loadmodel/profile` changes it, from an
/// owner, with no passkey. A box that leaves `away_until_ms` out does not
/// plan for an empty house, and one that says `enabled: false` has no
/// consumption forecast: neither is offered the choice.
///
/// The screen shows what the box holds. A choice on its way waits beside
/// it; a refusal or a lost connection leaves the box's state and says why.
/// The box goes back to Home by itself at the return time, so a time that
/// has passed is Home here too, and the box is asked again.
@Observable
@MainActor
public final class AwayModel {
    /// What the box holds.
    public struct Status: Equatable, Sendable, Codable {
        public var away: Bool
        /// When the house is lived in again, Unix time in ms. Nil: no end,
        /// or at home.
        public var untilMs: Double?

        public init(away: Bool, untilMs: Double? = nil) {
            self.away = away
            self.untilMs = away ? untilMs : nil
        }

        /// The box's answer, or nil where it offers no choice: a box with
        /// no consumption forecast, or one from before the plan followed
        /// the choice, which sends no `away_until_ms`.
        public init?(_ json: JSON) {
            if json["enabled"]?.bool == false { return nil }
            guard let profile = json["profile"]?.string, let until = json["away_until_ms"]?.number else { return nil }
            self.init(away: profile == "away", untilMs: until > 0 ? until : nil)
        }

        /// Away at a moment: a return time that has passed is home, as on
        /// the box, which needs no timer for it.
        public func isAway(atMs now: Double) -> Bool {
            away && (untilMs.map { now < $0 } ?? true)
        }
    }

    /// What an owner asks for.
    public enum Ask: Equatable, Sendable {
        case home
        /// Away until a time, or with no end.
        case away(untilMs: Double?)
    }

    public enum Phase: Equatable, Sendable {
        /// Not read yet.
        case unknown
        case ready
        /// The box offers no choice: older software, or no forecast.
        case absent
    }

    public nonisolated static let readPath = "/api/loadmodel"
    public nonisolated static let writePath = "/api/loadmodel/profile"
    /// How long the box's answer stands when someone starts looking again.
    /// It changes on the box's page or another phone, never often.
    nonisolated static let standMs: Double = 15 * 60_000
    /// The box takes a return time up to a year ahead; the picker stops a
    /// day short of it, so a slow send is never refused.
    public nonisolated static let longestMs: Double = 364 * 86_400_000
    /// The nearest return time the picker offers.
    public nonisolated static let soonestMs: Double = 5 * 60_000

    public private(set) var status: Status?
    public private(set) var phase = Phase.unknown
    /// What was asked for, while it is on its way to the box.
    public private(set) var pending: Ask?
    /// The last write failed: the box's own words, or a sentence.
    public private(set) var problem: String?
    /// Moves when a return time passes, so the screens draw Home.
    public private(set) var returns = 0

    @ObservationIgnored private unowned let site: SiteModel
    @ObservationIgnored private var ask: LiveAsk?
    @ObservationIgnored private var active = 0
    @ObservationIgnored private var want = 0
    @ObservationIgnored private var returning: Cancellable?

    /// What `away-<site>` holds: the box's last answer, so Plan says Away
    /// at once on the next launch, and the box's answer corrects it.
    struct File: Codable, Equatable {
        static let version = 1
        var version = File.version
        var status: Status?
        var absent = false
    }

    public init(site: SiteModel) {
        self.site = site
        if let kept = site.keptFile(File.self, "away"), kept.version == File.version {
            status = kept.status
            if kept.absent { phase = .absent } else if kept.status != nil { phase = .ready }
        }
        site.keepFile("away") { [weak self] () -> File? in
            guard let self, self.phase != .unknown else { return nil }
            return File(status: self.status, absent: self.phase == .absent)
        }
        awaitReturn()
    }

    // MARK: What the screens show

    /// The choice is drawn: the box plans for an empty house and has said
    /// which it is. A viewer sees it too.
    public var offered: Bool { site.hasPassthrough && phase == .ready && status != nil }

    /// Only an owner changes it.
    public var mayChange: Bool { site.canConfigure && site.hasPassthrough }

    /// An owner whose box has spoken on a live stream: a change can reach
    /// it.
    public var reachable: Bool {
        mayChange && offered && site.heardFromBox && site.standing.phase == .streaming && site.carrier != .cache
    }

    /// A change can go now: nothing else is on its way.
    public var canChange: Bool { reachable && pending == nil }

    /// Away now, as the box holds it.
    public var isAway: Bool {
        _ = returns
        return status?.isAway(atMs: site.scheduler.nowMs) ?? false
    }

    /// The return time the box holds while away, or nil.
    public var untilMs: Double? { isAway ? status?.untilMs : nil }

    /// The return time on screen: the one asked for while it is on its
    /// way, else the box's.
    public var shownUntilMs: Double? {
        if case .away(let until)? = pending { return until }
        return untilMs
    }

    /// The household's time zone: a return time is a time at the house.
    public var zone: TimeZone { EVText.householdZone(boxTZ: site.standing.box?.tz) }

    public var nowMs: Double { site.scheduler.nowMs }

    /// "Away until Fri 16:00", or "Away" with no end. Nil at home, and
    /// where the box offers no choice.
    public var line: String? {
        guard offered, isAway else { return nil }
        return Self.line(untilMs: untilMs, nowMs: nowMs, zone: zone)
    }

    public nonisolated static func line(untilMs: Double?, nowMs: Double, zone: TimeZone) -> String {
        guard let untilMs else { return AwayWords.text("Away") }
        return AwayWords.format("Away until %@", AppWords.day(untilMs, nowMs: nowMs, zone: zone))
    }

    /// The same in the width of a tile: "Away · Fri 16:00", the clock
    /// alone for a return today, and the date alone past the week.
    public var brief: String? {
        guard offered, isAway else { return nil }
        return Self.brief(untilMs: untilMs, nowMs: nowMs, zone: zone)
    }

    public nonisolated static func brief(untilMs: Double?, nowMs: Double, zone: TimeZone) -> String {
        guard let untilMs else { return AwayWords.text("Away") }
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = zone
        let at = Date(timeIntervalSince1970: untilMs / 1000)
        let now = Date(timeIntervalSince1970: nowMs / 1000)
        let days = cal.dateComponents([.day], from: cal.startOfDay(for: now), to: cal.startOfDay(for: at)).day ?? 0
        let clock = AppWords.clock(untilMs, zone: zone)
        let when: String
        switch days {
        case ...0: when = clock
        case 1..<7: when = "\(AppWords.text(EVText.dayLabels[(cal.component(.weekday, from: at) + 5) % 7])) \(clock)"
        default:
            let c = cal.dateComponents([.day, .month], from: at)
            when = "\(c.day ?? 1) \(AppWords.text(AppWords.monthLabels[((c.month ?? 1) + 11) % 12]))"
        }
        return "\(AwayWords.text("Away")) · \(when)"
    }

    /// The sentence under the choice: what failed, why it rests, or what
    /// the box will do.
    public var foot: String {
        if let problem { return problem }
        if !mayChange { return AppWords.text("Only the owner of this home can change that.") }
        guard isAway else { return AwayWords.text("Away tells the plan to expect an empty house.") }
        return untilMs == nil
            ? AwayWords.text("Away until you choose Home.")
            : AwayWords.text("Your box goes back to Home by itself at that time.")
    }

    /// The return time a new choice starts from: this hour tomorrow.
    public nonisolated static func suggestedUntilMs(nowMs: Double) -> Double {
        let hour: Double = 3_600_000
        return ((nowMs + 24 * hour) / hour).rounded(.up) * hour
    }

    /// The write's body.
    public nonisolated static func body(_ ask: Ask) -> JSON {
        switch ask {
        case .home: return .object([("profile", .string("home"))])
        case .away(nil): return .object([("profile", .string("away"))])
        case .away(let until?): return .object([("profile", .string("away")), ("until_ms", .number(until.rounded()))])
        }
    }

    // MARK: Reading

    /// Someone looks: Plan, or the mode sheet.
    public func activate() {
        active += 1
        if ask == nil {
            ask = LiveAsk(site: site, ttlMs: Self.standMs, want: { [weak self] in
                guard let self, self.active > 0, self.site.hasPassthrough else { return nil }
                return "away \(self.want)"
            }, ask: { [weak self] in try await self?.load() })
        }
        ask?.evaluate()
    }

    public func deactivate() {
        active = max(0, active - 1)
        ask?.evaluate()
    }

    func load() async throws {
        do {
            take(try await site.callBox(.get, Self.readPath))
        } catch let e as BoxAPIError where e.status == 404 || e.code == "E_UNKNOWN_OP" {
            status = nil
            phase = .absent
            awaitReturn()
        }
        // Any other failure leaves what is shown; the ask comes again.
    }

    /// The box's answer to a read: its state, or that it offers no choice.
    private func take(_ json: JSON?) {
        if let next = json.flatMap(Status.init) {
            status = next
            phase = .ready
        } else {
            status = nil
            phase = .absent
        }
        awaitReturn()
    }

    /// At the return time the box is home again by itself: draw it, and
    /// ask the box.
    private func awaitReturn() {
        returning?.cancel()
        returning = nil
        guard let status, status.away, let until = status.untilMs else { return }
        let wait = until - site.scheduler.nowMs
        guard wait > 0 else { return }
        returning = site.scheduler.after(wait + 1_000) { [weak self] in
            guard let self else { return }
            self.returns += 1
            self.want += 1
            self.ask?.evaluate()
        }
    }

    // MARK: Changing it

    /// Home, or Away. The box decides: what it answers is what shows, and
    /// a write that failed leaves its state and says why. True once the
    /// box took it.
    @discardableResult
    public func set(_ ask: Ask) async -> Bool {
        guard canChange else { return false }
        if case .away(let until?) = ask, until <= site.scheduler.nowMs {
            problem = AwayWords.text("That time has passed. Choose a later one.")
            return false
        }
        pending = ask
        problem = nil
        defer { pending = nil }
        do {
            let json = try await site.callBox(.post, Self.writePath, body: Self.body(ask))
            if let next = json.flatMap(Status.init) {
                status = next
                phase = .ready
                awaitReturn()
            } else {
                // An answer without the state: ask the box what it holds.
                try? await load()
            }
            return true
        } catch let e as BoxAPIError {
            problem = e.said ?? (e.code == "E_NO_ANSWER" ? AwayWords.text("Your box didn't answer. Nothing has changed.") : e.help)
        } catch {
            problem = AwayWords.text("Your box didn't answer. Nothing has changed.")
        }
        return false
    }
}

/// The words of Home and Away, in English or Swedish. Keyed by the English,
/// so a missing entry shows English; a test reads the sources and fails on
/// any sentence without Swedish.
public enum AwayWords {
    public static func text(_ en: String) -> String {
        AppWords.language == .sv ? (sv[en] ?? AppWords.text(en)) : en
    }

    public static func format(_ en: String, _ args: String...) -> String {
        var out = text(en)
        for a in args {
            guard let r = out.range(of: "%@") else { break }
            out.replaceSubrange(r, with: a)
        }
        return out
    }

    static let sv: [String: String] = [
        "Home or away": "Hemma eller borta",
        "Home": "Hemma",
        "Away": "Borta",
        "FTW plans for your usual use.": "FTW planerar för er vanliga förbrukning.",
        "FTW plans for an empty house. Heating and car charging stay as they are.": "FTW planerar för ett tomt hus. Värme och billaddning ändras inte.",
        "Back at a set time": "Tillbaka en bestämd tid",
        "Back": "Tillbaka",
        "Away until %@": "Borta till %@",
        "Away tells the plan to expect an empty house.": "Borta säger åt planen att räkna med ett tomt hus.",
        "Away until you choose Home.": "Borta tills du väljer Hemma.",
        "Your box goes back to Home by itself at that time.": "Boxen går tillbaka till Hemma av sig själv vid den tiden.",
        "That time has passed. Choose a later one.": "Den tiden har passerat. Välj en senare.",
        "Your box didn't answer. Nothing has changed.": "Boxen svarade inte. Inget har ändrats.",
    ]
}
