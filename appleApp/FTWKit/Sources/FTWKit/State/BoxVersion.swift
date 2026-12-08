import Foundation
import FTWShared
import Observation

/// What `GET /api/version/check` says: the version that runs, the newest on
/// the box's channel and whether the box can take it. Only a native install
/// answers it. Docker and Home Assistant answer 503, because something else
/// updates FTW there.
public struct VersionCheck: Equatable, Sendable {
    public var current: String
    public var native: Bool
    public var latest: String
    /// The release's notes, as the box read them from GitHub.
    public var notes: String
    public var notesURL: URL?
    public var updateAvailable: Bool
    public var installReady: Bool
    public var fullBackupRequired: Bool
    /// A release that failed on this box: its first start did not reach
    /// control, and the box went back.
    public var lastFailed: String
    /// The box's last check for a newer release failed.
    public var err: String

    public init(_ json: JSON) {
        current = json["current"]?.string ?? ""
        native = json["native"]?.bool == true
        latest = json["latest"]?.string ?? ""
        notes = json["release_body"]?.string ?? ""
        notesURL = json["release_notes_url"]?.string.flatMap(URL.init(string:))
        updateAvailable = json["update_available"]?.bool == true
        installReady = json["install_ready"]?.bool == true
        fullBackupRequired = json["full_backup_required"]?.bool == true
        lastFailed = json["last_failed"]?.string ?? ""
        err = json["err"]?.string ?? ""
    }
}

/// What the version row offers, from one answer of the box. The same order
/// as the box's own page: nothing newer, a failed check, a change to stored
/// data, a box not ready, then the button.
public enum UpdateOffer: Equatable, Sendable {
    /// Nothing newer on the box's channel.
    case current
    case update(String)
    /// The newer version failed on this box before. Sent again only when
    /// the owner asks, with `retry`.
    case retry(String)
    /// The newer version changes stored data, which a native update cannot
    /// take yet.
    case storedData(String)
    /// The box's release slots are not ready, or it has no room.
    case notReady(String)
    /// The box could not check just now.
    case checkFailed

    public init(_ c: VersionCheck) {
        guard c.updateAvailable, !c.latest.isEmpty else {
            self = c.err.isEmpty ? .current : .checkFailed
            return
        }
        if !c.err.isEmpty { self = .checkFailed; return }
        if c.fullBackupRequired { self = .storedData(c.latest); return }
        if !c.installReady { self = .notReady(c.latest); return }
        self = c.lastFailed == c.latest ? .retry(c.latest) : .update(c.latest)
    }

    /// The version a tap would install, when the box takes one.
    public var target: String? {
        switch self {
        case .update(let v), .retry(let v): return v
        default: return nil
        }
    }

    /// The newer version the box knows, sendable or not.
    public var newer: String? {
        switch self {
        case .update(let v), .retry(let v), .storedData(let v), .notReady(let v): return v
        case .current, .checkFailed: return nil
        }
    }
}

/// The box's saved record of its last update, `GET
/// /api/version/update/status`. It sits beside the release slots, so the
/// Core that starts next serves how the run ended.
public struct UpdateStatus: Equatable, Sendable {
    public var state: String
    public var action: String
    public var target: String
    /// The run's name: when the box accepted it, as the box wrote it.
    public var startedAt: String
    public var message: String
    public var step: Int
    public var totalSteps: Int
    public var progressBytes: Double
    public var totalBytes: Double

    public init(_ json: JSON) {
        state = json["state"]?.string ?? "idle"
        action = json["action"]?.string ?? ""
        target = json["target"]?.string ?? ""
        startedAt = json["started_at"]?.string ?? ""
        message = json["message"]?.string ?? ""
        step = Int(json["step"]?.number ?? 0)
        totalSteps = Int(json["total_steps"]?.number ?? 0)
        let bytes = json["progress_unit"]?.string == "bytes"
        progressBytes = bytes ? json["progress_current"]?.number ?? 0 : 0
        totalBytes = bytes ? json["progress_total"]?.number ?? 0 : 0
    }

    public var inFlight: Bool { ["starting", "pulling", "checking", "restarting"].contains(state) }
}

/// One line of an update's progress.
public struct UpdateStep: Equatable, Sendable, Identifiable {
    public enum Mark: Equatable, Sendable { case waiting, now, done, failed }
    public var id: Int
    public var title: String
    public var detail: String?
    public var mark: Mark
}

/// The box's version and, on a native install, the newer one and the
/// button that installs it. Settings shows it under the home.
///
/// The version that runs comes from the box's hello, so it is known
/// before any read and changes the moment the box comes back on another
/// one. An owner's phone also reads `GET /api/version/check`; a box that
/// asks for Face ID first (a Core from before srcfl/ftw#2027) gets a button
/// that runs the ceremony and then reads.
///
/// An update is one `POST /api/version/update`, with the ceremony. The box
/// then downloads, checks and restarts on its own. No push reports that, so
/// the phone reads the box's saved status every two seconds while the run
/// lasts and the session streams, as the box's own page does. The restart
/// drops the session, which comes back by itself; the status then says how
/// the run ended and the hello says what runs.
@Observable
@MainActor
public final class BoxVersion {
    public enum Host: Equatable, Sendable {
        case homeAssistant(String?)
        /// Docker, or a Core started without the launcher.
        case other
    }

    public enum Phase: Equatable, Sendable {
        /// Not read yet.
        case unknown
        /// The box wants Face ID before it says.
        case askFirst
        case native(VersionCheck)
        /// Something else updates FTW on this box.
        case host(Host)
        /// A box without the version routes.
        case oldBox
    }

    public enum Outcome: Equatable, Sendable {
        case done
        /// The box's own words on why.
        case failed(String)
    }

    /// The update this phone follows.
    public struct Run: Equatable, Sendable {
        public var target: String
        /// What ran when the owner asked.
        public var from: String
        public var startedAt: String?
        /// The box's run before this one, to tell them apart while the
        /// accepted reply is lost.
        var prior: String?
        public var status: UpdateStatus?
        /// The request is on its way and the box has not accepted it.
        public var sending: Bool
        public var outcome: Outcome?
    }

    public private(set) var phase = Phase.unknown
    public private(set) var run: Run?
    /// The last read or request failed, with a sentence to show.
    public private(set) var problem: String?
    /// A read with Face ID, or the update request, is on its way.
    public private(set) var busy = false

    static let followMs: Double = 2_000
    /// Reads of the box's status, with the session up, that show no run of
    /// this request before it counts as one the box never started. The box
    /// writes the run's status before it answers, so the first read after a
    /// reconnect already shows it; three allow for a read that overtook it.
    static let unseenReads = 3
    /// The first wait before reading again after the box could not answer,
    /// doubled each time up to the last.
    static let retryFirstMs: Double = 5_000
    static let retryLastMs: Double = 60_000

    @ObservationIgnored private unowned let site: SiteModel
    @ObservationIgnored private var readAtMs: Double?
    @ObservationIgnored private var poll: Cancellable?
    @ObservationIgnored private var token: Int?
    @ObservationIgnored private var wasStreaming = false
    @ObservationIgnored private var generation = 0
    @ObservationIgnored private var loading = false
    /// Status reads since the request that showed no run of it.
    @ObservationIgnored private var unseen = 0
    @ObservationIgnored private var retry: Cancellable?
    @ObservationIgnored private var retryMs = BoxVersion.retryFirstMs

    public init(site: SiteModel) {
        self.site = site
        token = site.observe { [weak self] in self?.sessionMoved() }
    }

    /// The version the box runs, from its hello.
    public var running: String? {
        let build = site.standing.box?.build ?? ""
        return build.isEmpty ? nil : build
    }

    /// Only an owner, over a box that serves its own API.
    public var canChange: Bool { site.canConfigure && site.hasPassthrough }
    /// Whether the box is listening, for a view that reads when it comes back.
    public var streaming: Bool { site.standing.phase == .streaming }
    /// Whether the box has spoken, so a sentence about it is not invented.
    public var heardFromBox: Bool { site.heardFromBox }

    public var offer: UpdateOffer? {
        if case .native(let check) = phase { return UpdateOffer(check) }
        return nil
    }

    /// The box is gone for the restart, or the session dropped mid-run.
    public var waitingForBox: Bool {
        guard let run, run.outcome == nil, !run.sending else { return false }
        return site.standing.phase != .streaming
    }

    // MARK: Reading

    /// Read the check when the last answer is older than `maxAgeMs`, and
    /// follow an update the box already runs. `force` has the box ask for
    /// releases now rather than answer from the half hour it keeps one:
    /// a pull asks so, as a release published since shows at once
    /// (Fredrik, 30 Nov 2026: the box kept saying there was nothing new).
    public func load(maxAgeMs: Double = 0, force: Bool = false) async {
        guard canChange, site.standing.phase == .streaming, !busy, !loading, phase != .askFirst else { return }
        if !force, let readAtMs, phase != .unknown, site.scheduler.nowMs - readAtMs < maxAgeMs { return }
        // The row and the page may both ask as the page opens: one read.
        loading = true
        defer { loading = false }
        await read(proof: false, force: force)
        await followRunning()
    }

    /// Follow an update the box already runs, from its page or another
    /// phone, once the check says the box updates itself.
    private func followRunning() async {
        guard run == nil, case .native = phase, let status = try? await status(), status.inFlight else { return }
        run = Run(target: status.target, from: running ?? "", startedAt: status.startedAt, status: status, sending: false)
        follow()
    }

    /// The box wants Face ID before it says: run the ceremony, then read.
    public func checkWithProof() async {
        guard canChange, !busy else { return }
        busy = true
        defer { busy = false }
        let outcome = await site.stepUp?() ?? .unavailable
        guard outcome == .done else {
            problem = UpdateWords.text(outcome.help ?? "")
            return
        }
        await read(proof: true)
        await followRunning()
    }

    private func read(proof: Bool, force: Bool = false) async {
        do {
            let (status, json) = try await send(.get, "/api/version/check", query: force ? ["force": "1"] : [:], stepUp: proof)
            readAtMs = site.scheduler.nowMs
            switch status {
            case 200..<300:
                let check = VersionCheck(json ?? .null)
                phase = check.native ? .native(check) : .host(.other)
                problem = nil
            case 503 where json?["error"]?.string == "self-update disabled":
                phase = .host(await host())
                problem = nil
            case 404:
                phase = .oldBox
                problem = nil
            default:
                // Starting, or a handler that failed: read again in a while.
                readAtMs = nil
                problem = SiteModel.statusHelp(status, nil)
                retryLater()
                return
            }
            answered()
        } catch let refusal as BoxRefusal {
            switch refusal.detail.code {
            case "E_NEEDS_STEP_UP" where !proof:
                phase = .askFirst
                problem = nil
            case "E_UNKNOWN_OP":
                phase = .oldBox
                problem = nil
            default:
                problem = SiteModel.refusalHelp(refusal.detail.code, refusal.detail.args)
            }
        } catch {
            problem = AppWords.text("Your box didn't answer. Still trying.")
            retryLater()
        }
    }

    /// The box answered: the next failure waits the shortest time again.
    private func answered() {
        retry?.cancel()
        retry = nil
        retryMs = Self.retryFirstMs
    }

    /// Read again once the box may answer, while the session streams; the
    /// page reads anyway when the session comes back.
    private func retryLater() {
        guard retry == nil else { return }
        let wait = retryMs
        retryMs = min(wait * 2, Self.retryLastMs)
        retry = site.scheduler.after(wait) { [weak self] in
            Task { @MainActor [weak self] in
                self?.retry = nil
                await self?.load()
            }
        }
    }

    /// Who updates FTW, on a box that does not update itself.
    private func host() async -> Host {
        guard let answer = try? await send(.get, "/api/components"), (200..<300).contains(answer.0),
              let bundle = answer.1?["bundle"], bundle["kind"]?.string == "home_assistant_addon" else { return .other }
        return .homeAssistant(bundle["version"]?.string)
    }

    private func status() async throws -> UpdateStatus? {
        let (status, json) = try await send(.get, "/api/version/update/status")
        guard (200..<300).contains(status), let json else { return nil }
        return UpdateStatus(json)
    }

    private func send(_ method: APIMethod, _ path: String, query: [String: String] = [:], body: JSON? = nil, stepUp: Bool = false) async throws -> (Int, JSON?) {
        let res = try await site.api(APIRequest(method: method, path: path, query: query, body: body?.encoded(), stepUp: stepUp))
        return (res.status, res.body.isEmpty ? nil : try? JSON(parsing: res.body))
    }

    // MARK: Updating

    /// Install the newer version the box offers. The box asks for Face ID,
    /// then downloads, checks and restarts on its own; this phone follows.
    public func update() async {
        guard canChange, !busy, run == nil || run?.outcome != nil,
              let offer, let target = offer.target else { return }
        busy = true
        defer { busy = false }
        problem = nil
        generation += 1
        unseen = 0
        run = Run(target: target, from: running ?? "", sending: true)
        // The box's run before this one, so the one this starts is told
        // from it. A run already under way, from the box's page or another
        // phone, is followed instead.
        let prior: UpdateStatus?
        do {
            prior = try await status()
        } catch {
            run = nil
            problem = AppWords.text("Your box didn't answer. Nothing has changed. Try again when the home is live.")
            return
        }
        if let prior, prior.inFlight {
            run = Run(target: prior.target, from: running ?? "", startedAt: prior.startedAt, status: prior, sending: false)
            follow()
            return
        }
        run?.prior = prior?.startedAt
        do {
            let body: JSON? = offer == .retry(target) ? .object([("retry", .bool(true))]) : nil
            let answer = try await site.callBox(.post, "/api/version/update", body: body)
            run?.sending = false
            run?.startedAt = answer?["started_at"]?.string
            if let accepted = answer?["target"]?.string, !accepted.isEmpty { run?.target = accepted }
            follow()
        } catch let e as BoxAPIError where e.code == "E_NO_ANSWER" {
            // It may have reached the box. Follow the status; never send
            // the request twice.
            run?.sending = false
            run?.startedAt = nil
            follow()
        } catch let e as BoxAPIError {
            run = nil
            if e.status == nil {
                // No ceremony, or a refusal that never reached the handler.
                problem = UpdateWords.text(e.help)
                return
            }
            if e.status == 503 {
                // Only "self-update disabled" says something else updates
                // FTW; any other 503 is a native box whose API is starting.
                // The check tells the two apart.
                await read(proof: false)
                if case .host = phase { return }
                problem = UpdateWords.text("Your box is still starting. Nothing has changed. Try again in a moment.")
                return
            }
            // 409 or 502: read again, so the row says why from the box's
            // own state; a run that started meanwhile is followed.
            await read(proof: false)
            problem = UpdateWords.text("Your box did not start the update. Nothing has changed.")
            if let now = try? await status(), now.inFlight {
                problem = nil
                run = Run(target: now.target, from: running ?? "", startedAt: now.startedAt, status: now, sending: false)
                follow()
            }
        } catch {
            run = nil
            problem = AppWords.text("That didn't work. Nothing on your box has changed.")
        }
    }

    /// Read the box's status again in two seconds, while the session streams.
    private func follow() {
        poll?.cancel()
        guard let run, run.outcome == nil, !run.sending, site.standing.phase == .streaming else { return }
        let mine = generation
        poll = site.scheduler.after(Self.followMs) { [weak self] in
            Task { @MainActor [weak self] in await self?.tick(mine) }
        }
    }

    private func tick(_ mine: Int) async {
        guard mine == generation, run?.outcome == nil, site.standing.phase == .streaming else { return }
        let read = try? await status()
        guard mine == generation, var run = self.run, run.outcome == nil else { return }
        if let read, Self.matches(read, run) {
            run.status = read
            if run.startedAt == nil {
                run.startedAt = read.startedAt
                if !read.target.isEmpty { run.target = read.target }
            }
            switch read.state {
            case "done": run.outcome = .done
            case "failed": run.outcome = .failed(read.message)
            default: break
            }
            self.run = run
            if run.outcome != nil {
                // What the box offers now: nothing newer, or a retry.
                await self.read(proof: false)
                return
            }
        } else if read != nil, run.startedAt == nil, !run.sending {
            unseen += 1
            if unseen >= Self.unseenReads {
                // The box answers, and no run of this request is there: it
                // never got it, or refused it with the answer lost. Nothing
                // is sent again; the button is back for the owner to press.
                self.run = nil
                await self.read(proof: false)
                if mine == generation, self.run == nil {
                    problem = UpdateWords.text("Your box did not start the update. Nothing has changed.")
                }
                return
            }
        }
        follow()
    }

    /// A status belongs to this run when the box named it so, or, with the
    /// accepted reply lost, when it is newer than the run before.
    nonisolated static func matches(_ status: UpdateStatus, _ run: Run) -> Bool {
        guard status.action.isEmpty || status.action == "update" else { return false }
        if let startedAt = run.startedAt { return status.startedAt == startedAt }
        return !status.startedAt.isEmpty && status.startedAt != (run.prior ?? "")
    }

    /// The session dropped or came back. Back, the status is read at once:
    /// a restart is over.
    private func sessionMoved() {
        let streaming = site.standing.phase == .streaming
        guard streaming != wasStreaming else { return }
        wasStreaming = streaming
        guard let run, run.outcome == nil, !run.sending else { return }
        if streaming {
            poll?.cancel()
            let mine = generation
            Task { @MainActor [weak self] in await self?.tick(mine) }
        } else {
            poll?.cancel()
        }
    }

    // MARK: What the screen says

    /// The update's three steps, lit as the box reports them.
    public var steps: [UpdateStep] {
        guard let run else { return [] }
        return Self.steps(run.status, outcome: run.outcome)
    }

    nonisolated public static func steps(_ status: UpdateStatus?, outcome: Outcome?) -> [UpdateStep] {
        let titles = ["Download", "Unpack and check", "Start the new version"]
        let at = status?.step ?? 0
        return titles.enumerated().map { i, title in
            let n = i + 1
            var mark: UpdateStep.Mark = n < at ? .done : n == at ? .now : .waiting
            switch outcome {
            case .done?: mark = .done
            case .failed?: if n == max(at, 1) { mark = .failed } else if n > at { mark = .waiting }
            case nil: break
            }
            var detail: String?
            if n == 1, let status, status.totalBytes > 0, mark == .now {
                detail = UpdateWords.format("%@ of %@", megabytes(status.progressBytes), megabytes(status.totalBytes))
            }
            return UpdateStep(id: n, title: UpdateWords.text(title), detail: detail, mark: mark)
        }
    }

    nonisolated static func megabytes(_ bytes: Double) -> String {
        AppWords.decimal(String(format: "%.1f", bytes / 1_000_000)) + "\u{00A0}MB"
    }

    /// One sentence for where the run is now.
    public var headline: String? {
        guard let run else { return nil }
        return Self.headline(run, running: running, streaming: site.standing.phase == .streaming)
    }

    nonisolated public static func headline(_ run: Run, running: String?, streaming: Bool) -> String {
        switch run.outcome {
        case .done?:
            return UpdateWords.format("%@ runs on your box.", running ?? run.target)
        case .failed?:
            let now = running ?? run.from
            if !now.isEmpty, now != run.target {
                return UpdateWords.format("%@ did not start, so your box went back to %@.", run.target, now)
            }
            return UpdateWords.format("The update stopped. %@ still runs.", now)
        case nil:
            break
        }
        if run.sending { return UpdateWords.text("Asking your box…") }
        if !streaming {
            return run.status?.state == "restarting"
                ? UpdateWords.text("Your box is restarting. This phone reconnects by itself.")
                : UpdateWords.text("Waiting for your box. This phone reconnects by itself.")
        }
        switch run.status?.state {
        case "pulling"?: return UpdateWords.format("Downloading %@…", run.target)
        case "checking"?: return UpdateWords.format("Checking %@…", run.target)
        case "restarting"?: return UpdateWords.format("Starting %@…", run.target)
        default: return UpdateWords.text("Your box accepted the update.")
        }
    }

    /// What the row says under the version, for the offer.
    nonisolated public static func sentence(_ offer: UpdateOffer, running: String) -> String {
        switch offer {
        case .current: return UpdateWords.text("FTW is up to date.")
        case .update: return UpdateWords.format("Your box downloads it, checks it and restarts on it. If it does not start, your box goes back to %@.", running)
        case .retry(let v): return UpdateWords.format("%@ did not start on your box before, so it went back to %@.", v, running)
        case .storedData(let v): return UpdateWords.format("%@ changes how your box stores its data, which an update from here cannot do yet. %@ stays installed.", v, running)
        case .notReady: return UpdateWords.text("Your box is not ready to update itself. Check its installation and free space on the box's own page.")
        case .checkFailed: return UpdateWords.text("Your box could not check for a newer version just now. It tries again by itself.")
        }
    }

    /// Who updates FTW, in a sentence.
    nonisolated public static func sentence(_ host: Host) -> String {
        switch host {
        case .homeAssistant: return UpdateWords.text("Home Assistant installs FTW's updates on this box.")
        case .other: return UpdateWords.text("FTW does not update itself on this box. With Docker, change FTW_VERSION in .env and run docker compose up -d --build.")
        }
    }
}

/// The release notes as lines a phone can show: headings, items and
/// paragraphs, with lines a list item wrapped onto joined again.
public enum ReleaseNotes {
    public enum Block: Equatable, Sendable {
        case heading(String)
        case item(String)
        case paragraph(String)
    }

    public static func blocks(_ markdown: String) -> [Block] {
        var out: [Block] = []
        var open: Block?
        func close() {
            if let open { out.append(open) }
            open = nil
        }
        for raw in markdown.components(separatedBy: .newlines) {
            let line = raw.trimmingCharacters(in: .whitespaces)
            if line.isEmpty { close(); continue }
            if line.hasPrefix("#") {
                close()
                let title = line.drop { $0 == "#" }.trimmingCharacters(in: .whitespaces)
                if !title.isEmpty { out.append(.heading(title)) }
                continue
            }
            if line.hasPrefix("- ") || line.hasPrefix("* ") {
                close()
                open = .item(String(line.dropFirst(2)))
                continue
            }
            switch open {
            case .item(let text)?: open = .item(text + " " + line)
            case .paragraph(let text)?: open = .paragraph(text + " " + line)
            default: open = .paragraph(line)
            }
        }
        close()
        return out
    }
}

/// The words of the box's version and its update, in English or Swedish.
/// Keyed by the English, so a missing entry shows English; a test reads the
/// sources and fails on any sentence without Swedish.
public enum UpdateWords {
    public static func text(_ en: String) -> String {
        AppWords.language == .sv ? (sv[en] ?? AppWords.text(en)) : en
    }

    public static func format(_ en: String, _ args: String...) -> String {
        var out = text(en)
        for a in args {
            guard let r = out.range(of: "%@") else { break }
            out.replaceSubrange(r, with: whole(a))
        }
        return out
    }

    /// A version keeps to one line: "v0.164.0-beta.1" breaks nowhere,
    /// with a non-breaking hyphen.
    public static func whole(_ a: String) -> String {
        guard a.first == "v" || a.first?.isNumber == true, a.contains(where: \.isNumber) else { return a }
        return a.replacingOccurrences(of: "-", with: "\u{2011}")
    }

    static let sv: [String: String] = [
        "Version": "Version",
        "FTW on your box": "FTW på boxen",
        "%@ is ready": "%@ finns",
        "Update FTW": "Uppdatera FTW",
        "Try this version again": "Försök med den här versionen igen",
        "Check for a newer version": "Sök efter en nyare version",
        "Your box wants to know it is you before it says whether a newer version exists.":
            "Boxen vill veta att det är du innan den säger om det finns en nyare version.",
        "Updates are chosen by this home's owner.": "Uppdateringar väljs av hemmets ägare.",
        "Shown when your box is in reach.": "Visas när boxen går att nå.",
        "Reading your box…": "Läser från din box…",
        "Runs now": "Körs nu",
        "Newer version": "Nyare version",
        "What's new in %@": "Nytt i %@",
        "Full release notes": "All versionsinformation",
        "Home Assistant app %@": "Home Assistant-app %@",
        "FTW is up to date.": "FTW är uppdaterad.",
        "Your box downloads it, checks it and restarts on it. If it does not start, your box goes back to %@.":
            "Boxen hämtar den, kontrollerar den och startar om på den. Om den inte startar går boxen tillbaka till %@.",
        "%@ did not start on your box before, so it went back to %@.":
            "%@ startade inte på boxen förra gången, så den gick tillbaka till %@.",
        "%@ changes how your box stores its data, which an update from here cannot do yet. %@ stays installed.":
            "%@ ändrar hur boxen lagrar sina data, och det kan en uppdatering härifrån inte göra än. %@ ligger kvar.",
        "Your box is not ready to update itself. Check its installation and free space on the box's own page.":
            "Boxen är inte redo att uppdatera sig. Kontrollera installationen och ledigt utrymme på boxens egen sida.",
        "Your box could not check for a newer version just now. It tries again by itself.":
            "Boxen kunde inte söka efter en nyare version just nu. Den försöker igen av sig själv.",
        "Home Assistant installs FTW's updates on this box.": "Home Assistant installerar FTW:s uppdateringar på den här boxen.",
        "FTW does not update itself on this box. With Docker, change FTW_VERSION in .env and run docker compose up -d --build.":
            "FTW uppdaterar inte sig själv på den här boxen. Med Docker ändrar du FTW_VERSION i .env och kör docker compose up -d --build.",
        "Your box did not start the update. Nothing has changed.": "Boxen startade inte uppdateringen. Inget har ändrats.",
        "Your box is still starting. Nothing has changed. Try again in a moment.": "Boxen startar fortfarande. Inget har ändrats. Försök igen om en stund.",
        "Download": "Hämta",
        "Unpack and check": "Packa upp och kontrollera",
        "Start the new version": "Starta den nya versionen",
        "%@ of %@": "%@ av %@",
        "%@ runs on your box.": "%@ körs på boxen.",
        "%@ did not start, so your box went back to %@.": "%@ startade inte, så boxen gick tillbaka till %@.",
        "The update stopped. %@ still runs.": "Uppdateringen avbröts. %@ körs fortfarande.",
        "Asking your box…": "Frågar boxen…",
        "Your box is restarting. This phone reconnects by itself.": "Boxen startar om. Telefonen ansluter igen av sig själv.",
        "Waiting for your box. This phone reconnects by itself.": "Väntar på boxen. Telefonen ansluter igen av sig själv.",
        "Downloading %@…": "Hämtar %@…",
        "Checking %@…": "Kontrollerar %@…",
        "Starting %@…": "Startar %@…",
        "Your box accepted the update.": "Boxen tog emot uppdateringen.",
        "The box said": "Boxen sa",
        // The ceremony's own words, from `StepUpOutcome`.
        "That needs your face or fingerprint. Try again when you are ready.":
            "Det kräver ditt ansikte eller fingeravtryck. Försök igen när du är redo.",
        "This phone found no passkey for FTW. On the box's page, open Settings → FTW app, choose Show pairing code and pair this phone again. Keep the passkey it makes.":
            "Telefonen hittade ingen passkey för FTW. Öppna Settings → FTW app på boxens sida, välj ”Show pairing code” och para telefonen igen. Behåll den passkey som skapas.",
    ]
}
