import Foundation
import Observation

/// The owner's choice to share the home's energy days with FTW research
/// (research.ftw.energy): GET and POST /api/research/share (srcfl/ftw#2147).
/// Off until the owner says yes. The box does the work; this phone only
/// asks and says what the box answered.
///
/// It is a free choice (Fredrik, 1 Dec 2026): asked once, on a card over
/// Now with two buttons of equal weight, and never again once the box says
/// it was answered (`asked`), whichever the answer. Settings keeps the
/// switch.
/// Only an owner sees either, and a box without the route shows nothing.
///
/// Stopping ends new uploads and the box forgets its key; the days sent
/// stay until the owner asks, by email, to have them deleted (Fredrik,
/// 8 Dec 2026). A box that began sharing before then keeps its old promise
/// and deletes what it sent (`stopDeletes`).
///
/// The last answer is kept in `research-<site>`, so Now's card and
/// Settings' row paint at once, and the box's answer corrects them. "Not now"
/// sends off, which deletes nothing on a box that does not share. It asks
/// the box first, so a card left open never stops sharing the owner turned
/// on elsewhere.
@Observable
@MainActor
public final class ResearchShare {
    /// What the box says about the choice.
    public struct Status: Codable, Equatable, Sendable {
        public var sharing: Bool
        /// False while a partner controls the site: nothing to ask.
        public var allowed: Bool
        /// The owner has answered, yes or not now. Nil from a box that
        /// does not keep the answer, which is never asked.
        public var asked: Bool?
        public var sentEpisodes: Int
        public var backfillDone: Bool
        public var deletesPending: Int
        /// Off deletes what the box sent: a key from before off kept the
        /// days. True from a box too old to say.
        public var stopDeletes: Bool
        public var lastError: String?
        public var lastUploadMs: Double?
        public var researchID: String?
        public var endpoint: String?

        public init(sharing: Bool, allowed: Bool, asked: Bool?, sentEpisodes: Int = 0, backfillDone: Bool = false, deletesPending: Int = 0,
                    stopDeletes: Bool = true, lastError: String? = nil, lastUploadMs: Double? = nil, researchID: String? = nil,
                    endpoint: String? = nil) {
            self.sharing = sharing
            self.allowed = allowed
            self.asked = asked
            self.sentEpisodes = sentEpisodes
            self.backfillDone = backfillDone
            self.deletesPending = deletesPending
            self.stopDeletes = stopDeletes
            self.lastError = lastError
            self.lastUploadMs = lastUploadMs
            self.researchID = researchID
            self.endpoint = endpoint
        }

        /// The box's answer, or nil when it is not one.
        public init?(_ json: JSON) {
            guard let sharing = json["sharing"]?.bool, let allowed = json["allowed"]?.bool else { return nil }
            self.init(
                sharing: sharing,
                allowed: allowed,
                asked: json["asked"]?.bool,
                sentEpisodes: max(0, Int(json["sent_episodes"]?.number ?? 0)),
                backfillDone: json["backfill_done"]?.bool ?? false,
                deletesPending: max(0, Int(json["deletes_pending"]?.number ?? 0)),
                stopDeletes: json["stop_deletes"]?.bool ?? true,
                lastError: json["last_error"]?.string.flatMap { $0.isEmpty ? nil : $0 },
                lastUploadMs: json["last_upload_ms"]?.number,
                researchID: json["research_id"]?.string.flatMap { $0.isEmpty ? nil : $0 },
                endpoint: json["endpoint"]?.string
            )
        }

        /// The phone's copy. A copy from before `stopDeletes` reads it as
        /// true, as from an older box, so it still paints at once.
        public init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            sharing = try c.decode(Bool.self, forKey: .sharing)
            allowed = try c.decode(Bool.self, forKey: .allowed)
            asked = try c.decodeIfPresent(Bool.self, forKey: .asked)
            sentEpisodes = try c.decode(Int.self, forKey: .sentEpisodes)
            backfillDone = try c.decode(Bool.self, forKey: .backfillDone)
            deletesPending = try c.decode(Int.self, forKey: .deletesPending)
            stopDeletes = try c.decodeIfPresent(Bool.self, forKey: .stopDeletes) ?? true
            lastError = try c.decodeIfPresent(String.self, forKey: .lastError)
            lastUploadMs = try c.decodeIfPresent(Double.self, forKey: .lastUploadMs)
            researchID = try c.decodeIfPresent(String.self, forKey: .researchID)
            endpoint = try c.decodeIfPresent(String.self, forKey: .endpoint)
        }
    }

    /// What the stop asks before it goes.
    public struct Stop: Equatable, Sendable {
        public var title: String
        /// Nil: the title says it all.
        public var message: String?
        public var button: String
    }

    public enum Phase: Equatable, Sendable {
        /// Not read yet.
        case unknown
        case ready
        /// The box has no such route: older software.
        case absent
    }

    public nonisolated static let path = "/api/research/share"

    public private(set) var status: Status?
    public private(set) var phase = Phase.unknown
    public private(set) var saving = false
    /// What the owner asked for, shown until the box answers.
    public private(set) var pending: Bool?
    /// The last write failed: the box's own words, or a sentence.
    public private(set) var problem: String?
    /// The owner answered the card from this phone, and the box took it.
    public private(set) var answered = false

    @ObservationIgnored private unowned let site: SiteModel
    @ObservationIgnored private var readAtMs: Double?
    @ObservationIgnored private var loading = false

    /// What `research-<site>` holds.
    struct File: Codable, Equatable {
        static let version = 1
        var version = File.version
        var status: Status?
        var absent = false
    }

    public init(site: SiteModel) {
        self.site = site
        if let kept = site.keptFile(File.self, "research"), kept.version == File.version {
            status = kept.status
            if kept.absent { phase = .absent } else if kept.status != nil { phase = .ready }
        }
        site.keepFile("research") { [weak self] () -> File? in
            guard let self, self.phase != .unknown else { return nil }
            return File(status: self.status, absent: self.phase == .absent)
        }
    }

    // MARK: What the screens show

    /// Only an owner, over a box that serves its own API.
    public var canChange: Bool { site.canConfigure && site.hasPassthrough }

    /// Settings' row: for an owner, once the box has a choice to show.
    public var rowShown: Bool { canChange && phase == .ready && status != nil }

    /// The switch: what the owner asked for until the box answers.
    public var on: Bool { pending ?? status?.sharing ?? false }

    /// The switch moves while the box can take it: on where this home may
    /// share, and off whenever it shares, so a partner's site can still
    /// stop.
    public var canToggle: Bool {
        guard let status, !saving, site.heardFromBox, site.standing.phase == .streaming else { return false }
        return status.allowed || status.sharing
    }

    /// Now's card, until this phone has answered it. Not the first thing a
    /// new home sees: it comes some hours later.
    public var asks: Bool {
        !answered && !site.isNew && Self.asks(status, owner: canChange && site.heardFromBox)
    }

    /// The one rule for the card: an owner, a home that may share and does
    /// not, and a box that keeps the answer and has none yet.
    public nonisolated static func asks(_ status: Status?, owner: Bool) -> Bool {
        guard owner, let status, let asked = status.asked else { return false }
        return status.allowed && !status.sharing && !asked
    }

    /// The one fact under the switch.
    public nonisolated static func fact(_ s: Status) -> String {
        if s.sharing {
            if !s.allowed { return ResearchWords.text("Paused. A partner controls this home.") }
            return s.sentEpisodes == 1
                ? ResearchWords.text("On. 1 day sent.")
                : ResearchWords.format("On. %@ days sent.", String(s.sentEpisodes))
        }
        if s.deletesPending > 0 { return ResearchWords.text("Off. Deleting what was sent…") }
        return s.allowed ? ResearchWords.text("Off.") : ResearchWords.text("Off. A partner controls this home.")
    }

    /// The line under the fact while sharing: the id the owner emails to
    /// have the days deleted. Nil when not sharing or the box sends none.
    public nonisolated static func idLine(_ s: Status) -> String? {
        guard s.sharing, let id = s.researchID else { return nil }
        return ResearchWords.format("Research id %@", id)
    }

    /// What Settings asks before it stops. A box that keeps its old promise
    /// deletes what it sent and says so; a newer one only stops, and names
    /// the id to email while the box still knows it.
    public nonisolated static func stop(_ s: Status?) -> Stop {
        guard let s, !s.stopDeletes else {
            return Stop(title: ResearchWords.text("Stop sharing and delete everything this box has sent?"), message: nil,
                        button: ResearchWords.text("Stop and delete"))
        }
        let message = s.researchID.map {
            ResearchWords.format("Days already sent stay with research. To have them deleted, email this id to support@sourceful.energy: %@. Note it first, because the box forgets it when you stop.", $0)
        } ?? ResearchWords.text("Days already sent stay with research.")
        return Stop(title: ResearchWords.text("Stop sharing?"), message: message, button: ResearchWords.text("Stop sharing"))
    }

    /// The write's body.
    public nonisolated static func body(_ share: Bool) -> JSON {
        .object([("sharing", .bool(share))])
    }

    // MARK: Reading

    /// Read the choice when the last answer is older than `maxAgeMs`.
    public func load(maxAgeMs: Double = 0) async {
        guard canChange, site.standing.phase == .streaming, !loading, !saving else { return }
        if maxAgeMs > 0, let readAtMs, site.scheduler.nowMs - readAtMs < maxAgeMs { return }
        loading = true
        defer { loading = false }
        do {
            take(try await site.callBox(.get, Self.path))
        } catch let e as BoxAPIError where e.status == 404 || e.code == "E_UNKNOWN_OP" {
            readAtMs = site.scheduler.nowMs
            phase = .absent
            status = nil
        } catch {
            // What is shown stays; the next look asks again.
        }
    }

    private func take(_ json: JSON?) {
        guard let next = json.flatMap(Status.init) else { return }
        readAtMs = site.scheduler.nowMs
        status = next
        phase = .ready
    }

    // MARK: Writing

    /// The card's answer. "Not now" asks the box first: a card left open a
    /// while must never turn off sharing the owner chose elsewhere since.
    public func answer(_ share: Bool) async {
        if !share {
            await load()
            guard asks else { return }
        }
        if await set(share) { answered = true }
    }

    /// Share, or stop. Stopping deletes what was sent only on a box that
    /// keeps its old promise (`stopDeletes`). A failed write leaves the
    /// choice as the box holds it, and says why. True once the box took it.
    @discardableResult
    public func set(_ share: Bool) async -> Bool {
        guard canChange, !saving else { return false }
        saving = true
        pending = share
        problem = nil
        defer {
            saving = false
            pending = nil
        }
        do {
            take(try await site.callBox(.post, Self.path, body: Self.body(share)))
            return true
        } catch let e as BoxAPIError {
            problem = e.said ?? (e.code == "E_NO_ANSWER" ? ResearchWords.text("Your box didn't answer. Try again.") : e.help)
        } catch {
            problem = ResearchWords.text("Your box didn't answer. Try again.")
        }
        return false
    }
}

/// The words of research sharing, in English or Swedish. Keyed by the
/// English, so a missing entry shows English; a test reads the sources and
/// fails on any sentence without Swedish.
public enum ResearchWords {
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
        "Help FTW plan better": "Hjälp FTW planera bättre",
        "Share your home's energy data with FTW research. It trains better forecasts and plans for every home. We'd really appreciate it.":
            "Dela hemmets energidata med FTW:s forskning. Den lär fram bättre prognoser och planer för alla hem. Vi uppskattar det mycket.",
        "Share": "Dela",
        "Not now": "Inte nu",
        "What goes": "Vad som skickas",
        "Share with research": "Dela med forskning",
        "Stop sharing and delete everything this box has sent?": "Sluta dela och radera allt som boxen har skickat?",
        "Stop and delete": "Sluta och radera",
        "Stop sharing?": "Sluta dela?",
        "Days already sent stay with research. To have them deleted, email this id to support@sourceful.energy: %@. Note it first, because the box forgets it when you stop.":
            "Dygn som redan skickats ligger kvar hos forskningen. Vill du få dem raderade, mejla detta id till support@sourceful.energy: %@. Spara det först, för boxen glömmer det när du slutar.",
        "Days already sent stay with research.": "Dygn som redan skickats ligger kvar hos forskningen.",
        "Stop sharing": "Sluta dela",
        "Research id %@": "Forsknings-id %@",
        "Cancel": "Avbryt",
        "On. 1 day sent.": "På. 1 dygn skickat.",
        "On. %@ days sent.": "På. %@ dygn skickade.",
        "Off.": "Av.",
        "Off. A partner controls this home.": "Av. En partner styr hemmet.",
        "Paused. A partner controls this home.": "Pausad. En partner styr hemmet.",
        "Off. Deleting what was sent…": "Av. Raderar det som skickats…",
        "Your box didn't answer. Try again.": "Boxen svarade inte. Försök igen.",
    ]
}
