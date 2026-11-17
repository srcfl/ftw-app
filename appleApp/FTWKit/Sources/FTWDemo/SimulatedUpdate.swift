import Foundation
import FTWKit

/// How the demo box is installed and what its updater knows, as Core's
/// `/api/version/*` routes answer (srcfl/ftw `api_selfupdate.go`). A native
/// box downloads, checks and restarts on the newer version; Docker and Home
/// Assistant answer 503, because something else updates FTW there.
@MainActor
public final class SimulatedUpdate {
    public enum Install: String, Sendable {
        case native, docker, homeAssistant
    }

    public var install = Install.native
    public var current = "v0.164.0-beta.1"
    public var latest = "v0.165.0-beta.1"
    public var notes = """
    ## Changes in this beta

    ### Minor Changes

    - The phone app can update a native box from Settings, with one button.

    ### Patch Changes

    - The plan keeps the car's goal when a cable comes out and goes back in
      within a minute.
    - A charger that reports no phases is read as three-phase again.
    """
    public var lastFailed = ""
    public var fullBackupRequired = false
    public var installReady = true
    /// A Core from before srcfl/ftw#2027: the check needs Face ID.
    public var checkNeedsStepUp = false
    /// The new version does not reach its first control tick, and the box
    /// goes back. Once: a retry starts.
    public var failsToStart = false
    public var downloadMs: Double = 3_000
    public var checkMs: Double = 1_500
    /// How long Core takes to stop once it wrote "restarting": its
    /// control loop, drivers and listeners close first.
    public var shutdownMs: Double = 3_000
    /// How long the box is away while it restarts.
    public var restartMs: Double = 4_000
    /// The bytes the download takes.
    public var packageBytes: Double = 31_400_000
    /// The saved record, as `GET /api/version/update/status` serves it.
    public private(set) var record: JSON = ["state": "idle"]
    public var status: UpdateStatus { UpdateStatus(record) }
    /// How many update requests the box accepted.
    public private(set) var accepted = 0
    /// The wire drops as the next update request goes out, so the box never
    /// gets it, and comes back a second later: the phone hears no answer.
    public var losesNextRequest = false
    /// How many more version requests answer a bare 503, as a route does in
    /// the seconds after Core starts. Not "self-update disabled": the box is
    /// native, just not ready to answer.
    public var unavailable = 0

    public init() {}

    var updateAvailable: Bool { !latest.isEmpty && latest != current }

    var disabled: (Int, JSON) { (503, ["error": "self-update disabled"]) }
    var starting: (Int, JSON) { (503, ["error": "the box is still starting"]) }

    private func notYet() -> Bool {
        guard unavailable > 0 else { return false }
        unavailable -= 1
        return true
    }

    func check() -> (Int, JSON) {
        if notYet() { return starting }
        guard install == .native else { return disabled }
        return (200, [
            "current": .string(current), "native": true, "channel": "beta", "channels": ["beta", "stable"],
            "latest": .string(latest), "release_body": .string(notes),
            "release_notes_url": .string("https://github.com/srcfl/ftw/releases/tag/\(latest)"),
            "update_available": .bool(updateAvailable), "install_ready": .bool(installReady),
            "full_backup_required": .bool(fullBackupRequired), "last_failed": lastFailed.isEmpty ? .null : .string(lastFailed),
            "skipped": false,
        ])
    }

    func statusAnswer() -> (Int, JSON) {
        if notYet() { return starting }
        guard install == .native else { return disabled }
        return (200, record)
    }

    func components() -> (Int, JSON) {
        var out: [(String, JSON)] = [("core", ["version": .string(current)])]
        if install == .homeAssistant { out.append(("bundle", ["kind": "home_assistant_addon", "version": .string(String(current.dropFirst()))])) }
        return (200, .object(out))
    }

    /// The POST, refused as Core refuses it, or accepted with 202 and run.
    func start(_ body: JSON?, scheduler: Scheduler, restart: @escaping @MainActor (Double, @escaping @MainActor () -> Void) -> Void) -> (Int, JSON) {
        if notYet() { return starting }
        guard install == .native else { return disabled }
        guard updateAvailable else { return (409, ["error": "no newer native release is available on this channel"]) }
        if !lastFailed.isEmpty, lastFailed == latest, body?["retry"]?.bool != true {
            return (409, ["error": .string(latest + #" failed on this box; send {"retry": true} to try it again"#)])
        }
        if fullBackupRequired { return (409, ["error": .string("\(latest) changes stored data, which a native update cannot take yet; \(current) stays installed")]) }
        guard installReady else { return (502, ["error": "selfupdate: native release slot not ready"]) }
        guard !status.inFlight else { return (409, ["error": "update already in progress"]) }
        accepted += 1
        let target = latest
        let startedAt = Self.stamp(scheduler.nowMs)
        write(state: "starting", target: target, startedAt: startedAt, message: "starting update", step: 0)
        scheduler.after(300) { [weak self] in self?.download(target, startedAt, scheduler: scheduler, restart: restart, at: 0) }
        return (202, ["status": "started", "action": "update", "target": .string(target), "started_at": .string(startedAt)])
    }

    private func download(_ target: String, _ startedAt: String, scheduler: Scheduler, restart: @escaping @MainActor (Double, @escaping @MainActor () -> Void) -> Void, at ms: Double) {
        guard ms < downloadMs else {
            write(state: "checking", target: target, startedAt: startedAt, message: "Unpacking and checking the release", step: 2)
            scheduler.after(checkMs) { [weak self] in
                guard let self else { return }
                self.write(state: "restarting", target: target, startedAt: startedAt, message: "Starting the new Core once", step: 3)
                scheduler.after(self.shutdownMs) { [weak self] in
                    guard let self else { return }
                    restart(self.restartMs) { [weak self] in self?.boot(target) }
                }
            }
            return
        }
        let share = min(1, ms / downloadMs)
        write(state: "pulling", target: target, startedAt: startedAt, message: "Downloading verified Core release", step: 1, bytes: packageBytes * share)
        scheduler.after(500) { [weak self] in self?.download(target, startedAt, scheduler: scheduler, restart: restart, at: ms + 500) }
    }

    /// The Core that starts next finishes the record: the new version
    /// reached control, or the launcher went back to the old one.
    private func boot(_ target: String) {
        if failsToStart {
            failsToStart = false
            lastFailed = target
            write(state: "failed", target: target, startedAt: status.startedAt, message: "New Core did not reach readiness; previous Core is running", step: 3)
        } else {
            current = target
            lastFailed = ""
            write(state: "done", target: target, startedAt: status.startedAt, message: "Core is ready on \(target)", step: 3)
        }
    }

    private func write(state: String, target: String, startedAt: String, message: String, step: Int, bytes: Double? = nil) {
        var pairs: [(String, JSON)] = [
            ("state", .string(state)), ("action", "update"), ("component", "core"), ("target", .string(target)),
            ("started_at", .string(startedAt)), ("message", .string(message)), ("step", .number(Double(step))), ("total_steps", 3),
        ]
        if let bytes {
            pairs += [("progress_current", .number(bytes.rounded())), ("progress_total", .number(packageBytes)), ("progress_unit", "bytes")]
        }
        record = .object(pairs)
    }

    /// RFC 3339 with milliseconds, as Go writes a time.
    static func stamp(_ ms: Double) -> String {
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return f.string(from: Date(timeIntervalSince1970: ms / 1000))
    }
}
