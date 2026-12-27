import Foundation
import FTWKit

/// A box that lives in this process: the other end of the protocol, for the
/// demo and for the tests. It speaks frames exactly as a box does, holds a
/// `SimulatedHouse`, and answers the same routes and commands the app uses.
///
/// It is not the box and says so: the demo runs behind its own band and
/// writes nothing to disk.
@MainActor
public final class SimulatedBox {
    public let house: SimulatedHouse
    let scheduler: Scheduler
    private let requireStepUp: Bool
    private var bootedAtMs: Double
    /// Its updater, and how it is installed.
    public let update = SimulatedUpdate()
    /// Set by the carrier: the box goes away for a restart and comes back.
    var onRestart: (@MainActor (Double, @escaping @MainActor () -> Void) -> Void)?
    /// Away for a restart: it hears nothing and sends nothing.
    public private(set) var down = false

    /// Frames to the app.
    public var send: (@MainActor (Bytes) -> Void)?

    private var subscription: Subscription?
    private var telemetry: Cancellable?
    private var seq: UInt64 = 0
    private var controlRev: UInt64 = 1
    private var lastSent: [Int: Double] = [:]
    public var booting = false
    /// Silence instead of answers, to test the app's deadlines.
    public var mute = false
    /// Ack commands but never report a result.
    public var neverConfirm = false
    /// How long the box takes from ack to result: the demo waits as a
    /// charger write does, so the receipt has a moment to show.
    public var resultDelayMs: Double = 0
    /// Holds one closed tile of the first history answer back this long,
    /// then sends it, as a slow box would: the app bridges the gap with an
    /// estimate meanwhile and the data grows into it. 0 sends all at once.
    public var holdTileMs: Double = 0
    /// `GET /api/cars` fails while the rest answers, as a read lost on the
    /// way does.
    public var carReadsFail = false
    /// History-only failures for native UI checks. Live keeps running.
    public var historyOnlyMissing = false
    public var historyUnavailable = false
    private var heldTile = false
    /// How long the box takes to serve a history query. Core serves one at
    /// a time per session, and a newer query ends the one it is serving
    /// with E_UNAVAILABLE "superseded" (srcfl/ftw,
    /// go/internal/appproto/history.go); with a wait, this box does the
    /// same. 0 answers at once.
    public var historyServeMs: Double = 0
    private var serving: (id: UInt32?, timer: Cancellable)?
    /// The history queries this box ended for a newer one.
    public private(set) var superseded = 0
    /// The plan as last made, with the quarter and revision it was made
    /// for. Core plans each quarter and sends the same plan until the next.
    var madePlan: (quarter: Double, rev: UInt64, plan: Plan)?
    /// The share of today the box has prices for, as
    /// `priced_coverage_pct`. Below 0.95 the grid widget marks its cost
    /// partial.
    public var pricedShare: Double = 1
    /// The share of each day the box knew the home's use, as
    /// `history_coverage_pct`. Core compares only that time
    /// (srcfl/ftw#2144), so the priced share never passes it.
    public var homeKnownShare: Double = 1
    /// The hour tomorrow's prices publish, local. 24 holds them back all
    /// day, as on a day the market is late.
    public var publishHour: Double = 14.5
    /// A Core with srcfl/ftw#1586 reads and sends the ready time as
    /// `time_of_day_min` on the household clock. Off, it is a Core that
    /// knows only `time_of_day_min_utc`.
    public var readsHouseholdClock = true
    /// Whether the box says when Charge now ends and how long it takes,
    /// as a Core from December 2026 does.
    public var saysHoldEnd = true
    /// Core's `MaxManualHold`, in seconds.
    let maxManualHoldS = 14_400
    /// A Core with srcfl/ftw#1643 puts each charger's share on the plan and
    /// pushes the plan when it replans. Off, it is a Core that does neither.
    public var pushesPlan = true
    /// How long the box takes to replan after a cable, a goal, a level or
    /// solar-only charging: its checks, the solve and the push's settle. The
    /// plan is pending meanwhile. A hold replans nothing, as in Core.
    public var replanMs: Double = 300
    private var replanning: Cancellable?
    /// How long an API answer waits to leave after the box made it: a slow
    /// box, whose answer can land after a newer push.
    public var answerDelayMs: Double = 0
    /// The last schedule body the app sent, as sent.
    public private(set) var lastScheduleBody: JSON?
    /// The box the demo is showing, for the demo's own controls (plug the
    /// car in or out). Nil outside the demo.
    public private(set) static weak var current: SimulatedBox?
    public private(set) var receivedCommands: [String] = []
    /// The last command's arguments, as sent.
    public private(set) var lastCommandArgs: CBOR?
    /// Every API request, as "METHOD /path", so a test can count reads.
    public private(set) var receivedRequests: [String] = []
    /// The same with its query, sorted: "GET /api/energy/daily days=7".
    public private(set) var receivedQueries: [String] = []
    /// A box from before Core 0.164, which reads no `?month=` and answers
    /// its last seven days.
    public var readsMonths = true
    /// Today's savings row carries the box's forecast to midnight, as Core
    /// does from srcfl/ftw#2135. False for an older box.
    public var forecastsToday = true
    /// How many days back the demo home's FTW came in: before that the box
    /// holds nothing. A test sets a longer record to hold a year against
    /// the year before.
    public var recordedDays = 75
    /// Every request frame in the order it came: `hist.query`, `plan.get`,
    /// `price.get`, `price.summary.get`, and each API request as
    /// "METHOD /path".
    public private(set) var asks: [String] = []
    /// Every price summary asked for: its window and what it groups by.
    public private(set) var summaryWindows: [(ClosedRange<Double>, String)] = []
    /// Every price window asked for, so a test can tell the days ahead
    /// from the days behind.
    public private(set) var priceWindows: [ClosedRange<Double>] = []
    /// Every history window asked for, as from and to.
    public private(set) var historyWindows: [ClosedRange<Double>] = []
    /// A box that hears a price window and never answers it, for the wait
    /// a phone out of reach sees.
    public var answersPrices = true
    public private(set) var stepUpsSeen = 0
    /// Its assistants, support grants, requests and audit log.
    public private(set) lazy var access = SimulatedAccess { [scheduler] in scheduler.nowMs }
    /// How long an answer about agents waits to leave: a box behind FTW
    /// Cloud, far from the phone.
    public var accessDelayMs: Double = 0
    /// A battery that does the opposite of what FTW asked, as Core then
    /// reports it: asked for 812 W one way while it runs the other.
    public var batteryNotFollowing = false
    /// A battery held by a limit or on standby, as Core reports it since
    /// srcfl/ftw#2068.
    public var batteryLimit: DemoBatteryLimit?
    /// The battery covers the home while the plan means to charge it.
    public var offPlan = false
    /// A Core with the control journal (GET /api/control/journal). Off, it
    /// is a box from before it, which answers 404.
    public var keepsJournal = true
    /// A Core with research sharing (GET and POST /api/research/share,
    /// srcfl/ftw#2147). Off, it is a box from before it, which answers 404.
    public var keepsResearch = true
    /// False while a partner controls the site.
    public var researchAllowed = true
    /// A Core that keeps whether the owner answered. Off, it sends no
    /// `asked`, as srcfl/ftw#2147 first shipped.
    public var keepsResearchAsked = true
    public internal(set) var researchSharing = false
    public internal(set) var researchAsked = false
    /// A key from before off kept the days: off then deletes them.
    public var researchStopDeletes = false
    /// The next write fails with this, as Core's 500 carries its error.
    public var researchFails: String?
    /// When sharing began: the box sends a day a second, as far back as
    /// its record goes.
    private var researchSince: Double?
    /// A Core whose plan follows Home and Away (srcfl/ftw#2552):
    /// `GET /api/loadmodel` says `away_until_ms`, and the profile route
    /// takes `until_ms` with no step-up. Off, it is a box from before it,
    /// which says the profile alone.
    public var plansAway = true
    /// A Core with a consumption forecast. Off, it says `enabled: false`.
    public var forecastsLoad = true
    /// The house stands empty, until `awayUntilMs` or with no end (0).
    public internal(set) var awayProfile = false
    public internal(set) var awayUntilMs: Double = 0
    /// The next profile write fails with this, as Core's 500 carries its
    /// error.
    public var awayFails: String?

    public nonisolated static let modes: [ModeInfo] = [
        ModeInfo(key: "planner_passive_arbitrage", label: "Passive arbitrage", tooltip: "Charge from the cheapest available source (PV when sunny, grid during cheap hours). Never exports from battery.", tier: "primary"),
        ModeInfo(key: "planner_arbitrage", label: "Active arbitrage", tooltip: "Full price arbitrage — charge cheap, discharge into expensive hours (battery may export to grid).", tier: "primary"),
        ModeInfo(key: "idle", label: "Stop batteries", tooltip: "Hold every battery at 0 W for as long as this mode is on.", tier: "advanced"),
        ModeInfo(key: "self_consumption", label: "Self (manual)", tooltip: "Manual self-consumption — PI chases grid target, no plan.", tier: "advanced"),
        ModeInfo(key: "peak_shaving", label: "Peak", tooltip: "Limit grid import to the configured peak limit.", tier: "advanced"),
        ModeInfo(key: "charge", label: "Charge", tooltip: "Force full charge regardless of price.", tier: "advanced"),
    ]

    /// What a box with a meter, an inverter, a battery and a charger
    /// offers. Registry names only; `ContractTests` checks.
    public nonisolated static let caps = [
        "status.core", "status.drivers", "history.5m", "history.1h", "history.etag", "cmd.lease",
        "cmd.readback", "der.battery", "der.ev", "plan.dispatch", "price.spot", "price.summary", "api.passthrough", "access.agents", "access.invites",
        "cmd.exchange",
    ]

    /// Capabilities this box offers beyond `caps`, for a test that needs a
    /// box of another build.
    public var moreCaps: [String] = []
    /// A Core from before srcfl/ftw#2183 has no `price.summary`: it leaves
    /// the capability out and the request unanswered.
    public var summarizesPrices = true

    /// A Core that keeps cars apart from chargers (`der.car`,
    /// srcfl/ftw#1650): the cars it keeps. Nil is a box from before cars,
    /// whose charger is the car.
    public var cars: [SimulatedCar]?
    /// The plan carries each charger's slots, cost and level
    /// (srcfl/ftw#2185). False is a box from before, which sends windows.
    public var slotsInPlan = true
    /// A Core that keeps a goal per weekday (`car.goals`, srcfl/ftw#2186)
    /// beside its cars. False is a box from before, which keeps one goal.
    public var keepsGoals = true
    /// The garage charger's plug-in on a box that keeps cars.
    public var garage: SimulatedSession?
    /// A box linked to FTW Cloud: hello carries its session information,
    /// with the table of opaque car ids for the cars it keeps then.
    public var linkedToCloud = false
    /// The key the box names as its own for FTW Cloud, when a demo FTW
    /// Cloud holds its signed copy; a placeholder otherwise.
    var cloudKey: Bytes?
    /// False for a box that never answers `hist.query`, as one going away.
    var answersHistory = true
    public var statisticsAvailable = true
    private var statisticsOn = false
    private var cloudCopyOn = true
    private var cloudTermsAccepted = false
    /// Every hello, and every sub, as they came.
    public private(set) var hellos = 0
    public private(set) var subs = 0
    /// The ids an owner removed, as `GET /api/cars` lists them.
    public internal(set) var removed: [String] = []
    var sessions = 0
    /// The session's energy when someone last set the plugged-in car's
    /// level, and when: the energy since makes it an estimate.
    var levelMarkWh: Double = 0
    var levelSetAtMs: Double?

    public init(scheduler: Scheduler, house: SimulatedHouse = SimulatedHouse(), requireStepUp: Bool = false, uptimeAtStartMs: Double = 3_600_000) {
        self.scheduler = scheduler
        self.house = house
        self.requireStepUp = requireStepUp
        bootedAtMs = scheduler.nowMs - uptimeAtStartMs
        house.step(nowMs: scheduler.nowMs, dtMs: 1_000)
    }

    var uptimeMs: Double { scheduler.nowMs - bootedAtMs }

    /// Move the house and send what a box would send for that second.
    public func tick(_ dtMs: Double = 1_000) {
        house.step(nowMs: scheduler.nowMs, dtMs: dtMs)
    }

    public func stop() {
        telemetry?.cancel()
        telemetry = nil
        serving?.timer.cancel()
        serving = nil
        send = nil
    }

    // MARK: Frames in

    public func receive(_ bytes: Bytes) {
        if mute || down { return }
        guard let frame = try? Frame.decode(bytes) else { return }
        let env = frame.envelope
        let body = env.b ?? CBOR.emptyMap
        if ["price.get", Contract.msgPriceSummaryGet, "hist.query", "plan.get"].contains(env.t) { asks.append(env.t) }
        switch env.t {
        case "hello":
            hellos += 1
            onHello(body)
        case "sub":
            subs += 1
            let first = subscription == nil
            subscription = Subscription(bucket: body["bucket"]?.int ?? 512, hz: body["hz"]?.double ?? 1)
            if first { sendSnap() }
            restartTelemetry()
        case "price.get":
            // The box decodes times into int64 and drops a body with a
            // fraction in one, answering nothing. So does this.
            guard let from = Self.wholeMs(body["fromMs"]), let to = Self.wholeMs(body["toMs"]) else { return }
            priceWindows.append(from...max(from, to))
            guard answersPrices else { return }
            sendBulk(Envelope(t: "price", id: env.id, b: pricesCBOR(from: from, to: to)))
        case Contract.msgPriceSummaryGet:
            guard summarizesPrices, let from = Self.wholeMs(body["fromMs"]), let to = Self.wholeMs(body["toMs"]) else { return }
            let per = body["per"]?.string ?? ""
            summaryWindows.append((from...max(from, to), per))
            switch priceSummary(from: from, to: to, per: per) {
            case .failure(let no): refuse(env.id, no.code, no.args)
            case .success(let answer):
                guard answersPrices else { return }
                sendBulk(Envelope(t: "price.summary", id: env.id, b: answer))
            }
        case "hist.query":
            guard answersHistory else { return }
            if historyUnavailable { refuse(env.id, "E_UNAVAILABLE", []); return }
            // The box refuses a malformed query by name and answers the rest
            // tile by tile, then once more to say it is done.
            guard let q = HistQuery(cbor: body), !q.series.isEmpty, q.toMs > q.fromMs else {
                refuse(env.id, "E_UNKNOWN_OP", [("t", .text("hist.query"))])
                return
            }
            historyWindows.append(q.fromMs...q.toMs)
            if historyServeMs > 0 {
                if let s = serving {
                    s.timer.cancel()
                    superseded += 1
                    refuse(s.id, "E_UNAVAILABLE", [("subsystem", .text("history")), ("reason", .text("superseded"))])
                }
                let id = env.id
                serving = (id, scheduler.after(historyServeMs) { [weak self] in
                    guard let self else { return }
                    self.serving = nil
                    for chunk in self.historyTiles(q) { self.sendBulk(Envelope(t: "hist.chunk", id: id, b: chunk.wire)) }
                    self.sendBulk(Envelope(t: "hist.end", id: id, b: HistEnd(resActual: q.res, gaps: []).wire))
                })
                return
            }
            var chunks = historyTiles(q)
            var held: HistChunk?
            if holdTileMs > 0, !heldTile, chunks.count >= 3 {
                // A closed tile in the middle, so measured data sits on
                // both sides of it.
                heldTile = true
                held = chunks.remove(at: chunks.count - 2)
            }
            for chunk in chunks { sendBulk(Envelope(t: "hist.chunk", id: env.id, b: chunk.wire)) }
            let end = Envelope(t: "hist.end", id: env.id, b: HistEnd(resActual: q.res, gaps: []).wire)
            if let held {
                scheduler.after(holdTileMs) { [weak self] in
                    self?.sendBulk(Envelope(t: "hist.chunk", id: env.id, b: held.wire))
                    self?.sendBulk(end)
                }
            } else {
                sendBulk(end)
            }
        case "plan.get":
            sendBulk(Envelope(t: "plan", id: env.id, b: sessionPlan().wire))
        case "api.req": onAPI(env.id, body)
        case "cmd": onCommand(body)
        case InvitationWire.create,InvitationWire.list,InvitationWire.cancel,AccessWire.msgList, AccessWire.msgAudit, AccessWire.msgKeySet, AccessWire.msgAdd, AccessWire.msgWiden,
             AccessWire.msgRevoke, AccessWire.msgConfirm:
            access.receive(env) { [weak self] reply in
                guard let self else { return }
                if self.accessDelayMs > 0 {
                    self.scheduler.after(self.accessDelayMs) { [weak self] in self?.sendBulk(reply) }
                } else {
                    self.sendBulk(reply)
                }
            }
        default: break
        }
    }

    /// An integer, as Go's int64 decoding demands; a float is refused.
    static func wholeMs(_ c: CBOR?) -> Double? {
        switch c {
        case .unsigned(let u)?: return Double(u)
        case .negative(let n)?: return -1 - Double(n)
        default: return nil
        }
    }

    private func onHello(_ body: CBOR) {
        // A new session: what the last one asked for ends with it, as in Core.
        serving?.timer.cancel()
        serving = nil
        let wantsSub = body["sub"]
        var pairs: [(String, CBOR)] = [
            ("proto", .int(Proto.max)),
            ("mode", .text(booting ? "booting" : "full")),
            ("box", .map([("id", .text("demo-box")), ("build", .text(update.current)), ("tz", .text(house.timeZone.identifier))])),
            ("clock", .map([("source", .text("ntp")), ("syncedAtMs", .number(scheduler.nowMs - 60_000)), ("uptimeMs", .number(uptimeMs))])),
            ("caps", .array((Self.caps.filter { summarizesPrices || $0 != Contract.capPriceSummary } + [Contract.capCloudLink] + moreCaps + (cars == nil ? [] : [Contract.capDerCar] + (keepsGoals ? [Contract.capCarGoals] : []))).map { .text($0) })),
            ("capsHash", .text("demo")),
            ("modes", .array(Self.modes.map { .map([("key", .text($0.key)), ("label", .text($0.label)), ("tooltip", .text($0.tooltip)), ("tier", .text($0.tier))]) })),
            ("role", .text(Contract.roleOwner)),
            ("scopes", .array(Contract.scopes.map { .text($0) })),
        ]
        if linkedToCloud, cars != nil { pairs.append(("cloud", cloudSession())) }
        if booting {
            pairs.append(("boot", .map([("phase", .text("vacuum")), ("pct", .int(40)), ("etaMs", .null)])))
        } else if let sub = wantsSub, sub.entries != nil {
            pairs.append(("subscribed", .bool(true)))
        }
        sendBulk(Envelope(t: "hello_ok", b: .map(pairs)))
        if !booting, let sub = wantsSub, sub.entries != nil {
            subscription = Subscription(bucket: sub["bucket"]?.int ?? 512, hz: sub["hz"]?.double ?? 1)
            sendSnap()
            restartTelemetry()
        }
    }

    // MARK: Telemetry

    var fields: [Int: Double] {
        var f: [Int: Double] = [
            Contract.FID.mode: Double(Self.modes.firstIndex { $0.key == house.modeKey } ?? 0),
            Contract.FID.gridW: house.gridW,
            Contract.FID.pvW: house.pvW,
            Contract.FID.batteryW: house.batteryW,
            Contract.FID.batterySoc: (house.socFraction * 1000).rounded(),
            // The house alone, as Core sends it: grid − battery − solar −
            // car. The car is its own field.
            Contract.FID.loadW: house.baseLoadW,
        ]
        f[Contract.FID.evW] = house.evWatts
        f.merge(phases) { $1 }
        // Both inverters report their rated AC power, so the box sends the
        // sum as the sun's scale.
        f[Contract.FID.pvRatedW] = 8_000
        return f
    }

    /// The grid's phases as Core sends them, in tenths of an ampere and
    /// signed by the site convention, under a 20 A fuse. The inverter and
    /// the car spread over all three; the house leans on L1.
    var phases: [Int: Double] {
        let even = (house.batteryW + house.pvW + house.evWatts) / 3
        let house = [0.45, 0.33, 0.22].map { $0 * self.house.baseLoadW }
        var f = [Contract.FID.gridFuseDA: 200.0]
        for (fid, load) in zip(Contract.FID.gridPhases, house) {
            f[fid] = ((load + even) / 230 * 10).rounded()
        }
        return f
    }

    private func sourcesCBOR() -> CBOR {
        let now = uptimeMs
        func src(_ kind: String, _ name: String) -> CBOR {
            .map([("kind", .text(kind)), ("name", .text(name)), ("lastOkMs", .number(now - 400)), ("staleAfterMs", .int(10_000)), ("state", .text("live"))])
        }
        // Keyed by driver, as Core keys them: a meter, a hybrid inverter with
        // the battery, a second inverter on the garage roof, and the charger.
        var all: [(String, CBOR)] = [("sdm630", src("meter", "sdm630")), ("sungrow", src("inverter", "sungrow")), ("fronius", src("inverter", "fronius")), ("easee", src("charger", "easee"))]
        // A box that keeps cars reads the Tesla's level through Home
        // Assistant, as Fredrik's does.
        if cars != nil { all.append(("tesla-ha", src("vehicle", "tesla-ha"))) }
        return .map(all)
    }

    private func sendSnap() {
        let f = fields
        lastSent = f
        let dict: [(String, CBOR)] = [
            ("1", .map([("name", .text("mode")), ("unit", .null), ("srcId", .null)])),
            ("2", .map([("name", .text("grid_w")), ("unit", .text("W")), ("srcId", .text("sdm630"))])),
            ("3", .map([("name", .text("pv_w")), ("unit", .text("W")), ("srcId", .text("sungrow"))])),
            ("4", .map([("name", .text("battery_w")), ("unit", .text("W")), ("srcId", .text("sungrow"))])),
            ("5", .map([("name", .text("battery_soc")), ("unit", .text("permille")), ("srcId", .text("sungrow"))])),
            ("6", .map([("name", .text("load_w")), ("unit", .text("W")), ("srcId", .text("sdm630"))])),
            ("10", .map([("name", .text("ev_w")), ("unit", .text("W")), ("srcId", .text("easee"))])),
            ("11", .map([("name", .text("grid_l1_da")), ("unit", .text("dA")), ("srcId", .text("sdm630"))])),
            ("12", .map([("name", .text("grid_l2_da")), ("unit", .text("dA")), ("srcId", .text("sdm630"))])),
            ("13", .map([("name", .text("grid_l3_da")), ("unit", .text("dA")), ("srcId", .text("sdm630"))])),
            ("14", .map([("name", .text("grid_fuse_da")), ("unit", .text("dA")), ("srcId", .null)])),
            ("15", .map([("name", .text("pv_rated_w")), ("unit", .text("W")), ("srcId", .null)])),
        ]
        sendBulk(Envelope(t: "snap", b: .map([
            ("uptimeMs", .number(uptimeMs)),
            ("controlRev", .unsigned(controlRev)),
            ("dict", .map(dict)),
            ("fields", .map(f.sorted { $0.key < $1.key }.map { (String($0.key), CBOR.number($0.value)) })),
            ("sources", sourcesCBOR()),
            ("dispatchBlockedBy", .array([])),
        ])))
    }

    private func restartTelemetry() {
        telemetry?.cancel()
        guard let sub = subscription else { return }
        let period = 1_000 / max(0.01, sub.hz)
        func loop() {
            telemetry = scheduler.after(period) { [weak self] in
                guard let self, self.send != nil else { return }
                self.tick(period)
                self.sendTelemetry()
                loop()
            }
        }
        loop()
    }

    /// A delta when something moved, a tick when nothing did: the same size
    /// and cadence either way.
    func sendTelemetry() {
        guard let sub = subscription, !mute else { return }
        seq += 1
        let f = fields
        let changed = f.filter { lastSent[$0.key] != $0.value }.sorted { $0.key < $1.key }
        lastSent = f
        let env: Envelope
        if changed.isEmpty {
            env = Envelope(t: "tick", b: .map([("seq", .unsigned(seq)), ("uptimeMs", .number(uptimeMs))]))
        } else {
            env = Envelope(t: "delta", b: .map([
                ("seq", .unsigned(seq)),
                ("uptimeMs", .number(uptimeMs)),
                ("fields", .map(changed.map { (String($0.key), CBOR.number($0.value)) })),
            ]))
        }
        if let frame = try? Frame.encode(lane: Frame.laneControl, envelope: env, bucket: sub.bucket) {
            send?(frame)
        }
    }

    // MARK: Prices

    func pricesCBOR(from: Double, to: Double) -> CBOR {
        // Quarter hours, as the Nordic day-ahead market has priced since
        // October 2025.
        let slotMs: Double = 900_000
        // Tomorrow's rates publish at 13:00 local.
        let midnight = scheduler.nowMs - house.hourOfDay(scheduler.nowMs) * 3_600_000
        let published = midnight + (house.hourOfDay(scheduler.nowMs) >= publishHour ? 48 : 24) * 3_600_000
        let end = min(to, published)
        var slots = [CBOR]()
        var t = (from / slotMs).rounded(.down) * slotMs
        while t < end {
            // What the box keeps: from the day it came in, less the hours
            // one fetch lost, as the summary says.
            guard holdsPrice(at: t) else { t += slotMs; continue }
            let total = house.priceAt(t)
            slots.append(.map([("startMs", .number(t)), ("durationMs", .number(slotMs)), ("spotMinor", .number((total * 0.6).rounded())), ("totalMinor", .number(total))]))
            t += slotMs
        }
        // The VAT rate the totals carry, as a box from srcfl/ftw#1949 says it.
        return .map([("zone", .text("SE3")), ("currency", .text("SEK")), ("slots", .array(slots)), ("stale", .bool(end < to)), ("vatPermille", .number(250))])
    }

    // MARK: Commands

    private func onCommand(_ body: CBOR) {
        let cmdId = body["cmdId"]?.string ?? ""
        let op = body["op"]?.string ?? ""
        let args = body["args"] ?? CBOR.emptyMap
        receivedCommands.append(op)
        lastCommandArgs = args
        if let notAfter = body["notValidAfterMs"]?.double, notAfter < uptimeMs {
            result(cmdId, "expired", error: ("E_CMD_EXPIRED", []))
            return
        }
        sendControl(Envelope(t: "cmd.ack", b: .map([("cmdId", .text(cmdId)), ("leaseId", .text("lease-\(cmdId.prefix(8))")), ("expiresAtMs", .number(uptimeMs + 60_000))])))
        if neverConfirm { return }
        if resultDelayMs > 0 {
            scheduler.after(resultDelayMs) { [weak self] in self?.act(cmdId, op, args) }
        } else {
            act(cmdId, op, args)
        }
    }

    private func act(_ cmdId: String, _ op: String, _ args: CBOR) {
        switch op {
        case Contract.opSetMode:
            guard let mode = args["mode"]?.string, Self.modes.contains(where: { $0.key == mode }) else {
                result(cmdId, "rejected", error: ("E_PRECONDITION", []))
                return
            }
            house.modeKey = mode
            // Choosing one of the two plans says whether the battery sells.
            if mode == "planner_arbitrage" { house.batteryExport = "allowed" }
            if mode == "planner_passive_arbitrage" { house.batteryExport = "not_allowed" }
            controlRev += 1
            result(cmdId, "applied", observed: Double(Self.modes.firstIndex { $0.key == mode } ?? 0))
            // Core sends the plan after an applied command on the session.
            sendBulk(Envelope(t: "plan", b: sessionPlan().wire))
        case Contract.opSiteTimeZonePropose:
            guard let tz = args["tz"]?.string, let zone = TimeZone(identifier: tz) else {
                result(cmdId, "rejected", error: ("E_UNKNOWN_OP", [("op", .text(op)), ("arg", .text("tz"))]))
                return
            }
            guard house.timeZone.identifier == "UTC" || house.timeZone.identifier == "GMT" else {
                result(cmdId, "rejected", error: ("E_PRECONDITION", [("op", .text(op)), ("tz", .text(house.timeZone.identifier))]))
                return
            }
            // Core stores it and restarts; the next hello names it.
            house.timeZone = zone
            result(cmdId, "applied")
        case Contract.opPlannerPrefsSet:
            let k = args["safety_k"]?.double
            let export = args["battery_export"]?.string
            guard k != nil || export != nil, export.map({ ["unknown", "not_allowed", "allowed"].contains($0) }) ?? true else {
                result(cmdId, "rejected", error: ("E_UNKNOWN_OP", [("op", .text(op))]))
                return
            }
            if let k { house.safetyK = max(0, min(2, k)) }
            if let export { house.batteryExport = export }
            // A planner mode follows the prefs; a manual one is left alone.
            if house.modeKey.hasPrefix("planner_") {
                house.modeKey = house.batteryExport == "allowed" ? "planner_arbitrage" : "planner_passive_arbitrage"
            }
            controlRev += 1
            // New prefs make a new plan, as Core replans on them.
            house.planRev += 1
            result(cmdId, "applied", observed: house.safetyK)
            sendBulk(Envelope(t: "plan", b: sessionPlan().wire))
        case Contract.opLoadpointHold:
            house.manualRestoreUnconfirmed = false
            if args["clear"]?.bool == true {
                house.manualHoldW = nil
            } else {
                let holdS = args["hold_s"]?.int ?? 0
                guard (0...maxManualHoldS).contains(holdS) else {
                    result(cmdId, "rejected", error: ("E_UNKNOWN_OP", [("op", .text(op)), ("arg", .text("hold_s"))]))
                    return
                }
                house.manualHoldW = args["power_w"]?.double ?? 0
                house.manualUntilMs = holdS > 0 ? scheduler.nowMs + Double(holdS) * 1000 : nil
            }
            result(cmdId, "applied", observed: house.manualHoldW ?? 0)
        case Contract.opLoadpointBoost:
            // Core's own check, in its order, with its reasons: Charge now
            // and a boost run together.
            let reserve = (args["min_battery_soc_pct"]?.double ?? 30) / 100
            let refusal: String? = !house.carPluggedIn ? "vehicle_unplugged"
                : house.surplusOnly ? "surplus_only"
                : house.socFraction <= reserve ? "battery_reserve_reached"
                : nil
            if args["cancel"]?.bool == true {
                house.boostUntilMs = nil
                house.lastBoostStop = "cancelled"
            } else if let refusal {
                result(cmdId, "rejected", error: ("E_UNAVAILABLE", [("op", .text(op)), ("reason", .text(refusal))]))
                return
            } else {
                house.boostReserve = reserve
                house.boostUntilMs = scheduler.nowMs + (args["duration_s"]?.double ?? 3_600) * 1000
                house.lastBoostStop = nil
            }
            // Read back, as Core does: 1 while it runs, 0 once stopped.
            result(cmdId, "applied", observed: house.boostUntilMs == nil ? 0 : 1)
        case Contract.opLoadpointSocSet:
            guard house.carPluggedIn else {
                result(cmdId, "rejected", error: ("E_UNAVAILABLE", [("op", .text(op)), ("reason", .text("unplugged"))]))
                return
            }
            house.carSocFraction = max(0, min(1, args["soc"]?.double ?? house.carSocFraction))
            house.carSocSource = "inferred"
            house.carReportedAtMs = house.carReportedAtMs.map { min($0, scheduler.nowMs - 1) }
            result(cmdId, "applied", observed: house.carSocFraction)
            replan()
        case Contract.opLoadpointSurplusOnlySet:
            house.surplusOnly = args["surplus_only"]?.bool ?? false
            result(cmdId, "applied", observed: house.surplusOnly ? 1 : 0)
            replan()
        case Contract.opSessionCarSet, Contract.opCarSocSet, Contract.opCarGoalSet, Contract.opCarAdd, Contract.opCarUpdate, Contract.opCarRemove:
            actCar(cmdId, op, args)
        default:
            result(cmdId, "rejected", error: ("E_UNKNOWN_OP", []))
        }
    }

    func result(_ cmdId: String, _ state: String, observed: Double? = nil, error: (String, [(String, CBOR)])? = nil, extra: [(String, CBOR)] = []) {
        var pairs: [(String, CBOR)] = [("cmdId", .text(cmdId)), ("state", .text(state))] + extra
        if let observed { pairs.append(("observed", .map([("value", .number(observed)), ("src", .text("core")), ("uptimeMs", .number(uptimeMs))]))) }
        if let error { pairs.append(("error", .map([("code", .text(error.0)), ("args", .map(error.1))]))) }
        sendControl(Envelope(t: "cmd.result", b: .map(pairs)))
    }

    // MARK: The box's own API

    enum Tier { case read, configure, actuate, local }

    /// Priced beside the route, never from the method, as the box does.
    static let routes: [(method: String, path: String, tier: Tier, op: String?)] = [
        ("GET", "/api/status", .read, nil),
        ("GET", "/api/control/journal", .read, nil),
        ("GET", "/api/notifications/rules", .read, nil),
        ("PUT", "/api/notifications/rules", .configure, nil),
        ("GET", "/api/cloud", .configure, nil),
        ("DELETE", "/api/cloud", .configure, nil),
        ("GET", "/api/cloud/stats-policy", .configure, nil),
        ("POST", "/api/cloud/grant", .configure, nil),
        ("DELETE", "/api/cloud/grant", .configure, nil),
        ("POST", "/api/cloud/stats", .configure, nil),
        ("DELETE", "/api/cloud/stats", .configure, nil),
        ("GET", "/api/energy/daily", .read, nil),
        ("GET", "/api/energy/peaks", .read, nil),
        ("GET", "/api/savings/daily", .read, nil),
        ("GET", "/api/savings/night", .read, nil),
        ("GET", "/api/loadpoints", .read, nil),
        ("GET", "/api/cars", .read, nil),
        ("GET", "/api/mpc/plan", .read, nil),
        ("GET", "/api/planner/prefs", .read, nil),
        ("GET", "/api/energy/history", .read, nil),
        ("POST", "/api/planner/prefs", .actuate, Contract.opPlannerPrefsSet),
        ("POST", "/api/loadpoints/{id}/vehicle", .configure, nil),
        ("PUT", "/api/loadpoints/{id}/schedule", .configure, nil),
        ("DELETE", "/api/loadpoints/{id}/schedule", .configure, nil),
        ("POST", "/api/loadpoints/{id}/soc", .actuate, Contract.opLoadpointSocSet),
        ("POST", "/api/mode", .actuate, Contract.opSetMode),
        ("GET", "/api/config", .local, nil),
        ("GET", "/api/support/dump", .local, nil),
        ("GET", "/api/version/check", .configure, nil),
        ("POST", "/api/version/update", .configure, nil),
        ("GET", "/api/version/update/status", .read, nil),
        ("GET", "/api/components", .read, nil),
        ("GET", "/api/research/share", .read, nil),
        ("POST", "/api/research/share", .configure, nil),
        ("GET", "/api/loadmodel", .read, nil),
        ("POST", "/api/loadmodel/profile", .configure, nil),
    ]

    static func match(_ method: String, _ path: String) -> (tier: Tier, op: String?, pattern: String, id: String?)? {
        let parts = path.split(separator: "/", omittingEmptySubsequences: false)
        for r in routes where r.method == method {
            let want = r.path.split(separator: "/", omittingEmptySubsequences: false)
            guard want.count == parts.count else { continue }
            var id: String?
            var ok = true
            for (a, b) in zip(want, parts) {
                if a == "{id}" { id = String(b).removingPercentEncoding } else if a != b { ok = false; break }
            }
            if ok { return (r.tier, r.op, r.path, id) }
        }
        return nil
    }

    private func onAPI(_ id: UInt32?, _ body: CBOR) {
        let method = body["method"]?.string ?? "GET"
        let path = body["path"]?.string ?? ""
        let stepUp = body["stepUp"]?.bool == true
        var query = [String: String]()
        for e in body["query"]?.entries ?? [] { if let k = e.key.string, let v = e.value.string { query[k] = v } }
        let requestBody = body["body"]?.byteString.flatMap { try? JSON(parsing: $0) }
        if update.losesNextRequest, method == "POST", path == "/api/version/update" {
            update.losesNextRequest = false
            onRestart?(1_000) {}
            return
        }
        receivedRequests.append("\(method) \(path)")
        receivedQueries.append(([method + " " + path] + query.sorted { $0.key < $1.key }.map { "\($0.key)=\($0.value)" }).joined(separator: " "))
        asks.append("\(method) \(path)")

        guard path.hasPrefix("/api/"), let route = Self.match(method, path) else {
            refuse(id, "E_UNKNOWN_OP", [])
            return
        }
        switch route.tier {
        case .local:
            refuse(id, "E_LOCAL_ONLY", [])
            return
        case .actuate:
            refuse(id, "E_USE_CMD", route.op.map { [("op", .text($0))] } ?? [])
            return
        case .configure:
            if stepUp { stepUpsSeen += 1 }
            // Core reads the version check without a ceremony since
            // srcfl/ftw#2027; an older Core asks for one.
            // The profile route asks for none, like a car's ready time
            // (srcfl/ftw#2552); before that Core it was never offered.
            let needsStepUp = route.pattern == "/api/version/check" ? update.checkNeedsStepUp
                : route.pattern == "/api/loadmodel/profile" && plansAway ? false : requireStepUp
            if needsStepUp && !stepUp {
                refuse(id, "E_NEEDS_STEP_UP", [])
                return
            }
        case .read:
            break
        }
        let (status, json) = answer(method, route.pattern, route.id, query, requestBody)
        guard answerDelayMs > 0 else {
            respond(id, status: status, json: json)
            return
        }
        scheduler.after(answerDelayMs) { [weak self] in self?.respond(id, status: status, json: json) }
    }

    /// Core's answer to "Are we in control?" for the demo's battery and
    /// charger, in the shape `control_feedback` has on a real box: the
    /// battery follows the plan and the meter saw it, the charger waits for
    /// the plan's hours or follows them.
    private func controlFeedback(_ now: Double) -> [JSON] {
        let mode = house.modeKey
        let bat = house.batteryW
        let moved = abs(bat) >= 100
        var battery: JSON = [
            "driver": "sungrow", "kind": "battery", "mode": .string(mode), "status": "following",
            "reason": moved ? "plan" : "idle", "severity": "info", "evidence": moved ? "confirmed" : "measured",
            "readings_fresh": true, "requested_w": .number(bat), "sent_w": .number(bat), "readback_w": .number(bat),
            "actual_w": .number((bat * 0.995).rounded()), "battery_soc": .number(house.socFraction), "tolerance_w": 150,
            "command_at_ms": .number(now - 4_000), "observed_at_ms": .number(now - 1_000),
            "site_confirmation": moved ? "confirmed" : "no_clear_change",
            "on_plan": .bool(!offPlan),
        ]
        if let batteryLimit {
            battery = batteryLimit.row(sungrow: battery, nowMs: now, sinceMs: now - 14 * 86_400_000)
        } else if batteryNotFollowing {
            let asked: Double = bat >= 0 ? -812 : 812
            battery = battery.setting("status", "not_following").setting("severity", "warning")
                .setting("reason", .string(moved ? "power_wrong_direction" : "no_power_response")).setting("evidence", "measured")
                .setting("requested_w", .number(asked)).setting("sent_w", .number(asked)).setting("readback_w", .number(asked))
                .setting("actual_w", .number(bat)).setting("site_confirmation", "no_clear_change")
        } else if moved {
            battery = battery.setting("confirmed_at_ms", .number(now - 2_000)).setting("site_evidence", [
                "device_change_w": .number((bat * 0.4).rounded()), "grid_change_w": .number((bat * 0.4).rounded()),
                "grid_before_w": .number(house.gridW - (bat * 0.4).rounded()), "grid_after_w": .number(house.gridW),
                "samples": 8, "window_s": 12, "tolerance_w": 120,
            ])
        }
        let ev = house.evWatts
        let charging = ev >= 100
        let car: JSON = [
            "driver": "easee", "kind": "ev", "mode": .string(mode), "status": charging ? "following" : "waiting",
            "reason": charging ? (house.manualHoldW != nil ? "manual_hold" : "plan") : (house.carPluggedIn ? "no_plan_budget" : "not_connected"),
            "severity": "info", "evidence": charging ? "measured" : "", "readings_fresh": true,
            "sent_w": .number(ev), "actual_w": .number(ev), "requested_a": charging ? .number((ev / 690).rounded()) : .null,
            "command_at_ms": .number(now - 60_000), "observed_at_ms": .number(now - 1_000),
            "site_confirmation": charging ? "device_response_unconfirmed" : "not_controlling",
        ]
        return [battery, car]
    }

    /// The box's notification rules, as Core seeds them: off, apart from
    /// FTW Cloud, access, which car, a device that does not follow and a
    /// newer FTW (srcfl/ftw#2033). A
    /// template rule the phone does not name rides along untouched.
    public private(set) var notifyOn = false
    public private(set) var notifyRules: [JSON] = [
        ["type": "driver_offline", "enabled": false, "threshold_s": 600, "priority": 4, "cooldown_s": 3600],
        ["type": "charging.connected", "enabled": false, "priority": 3, "cooldown_s": 60],
        ["type": "charging.session_complete", "enabled": false, "priority": 3],
        ["type": "charging.interrupted", "enabled": false, "priority": 4, "cooldown_s": 3600],
        ["type": "charging.goal_at_risk", "enabled": false, "priority": 4],
        ["type": "update.available", "enabled": true, "priority": 3],
        ["type": "update.installed", "enabled": false, "priority": 2],
        ["type": "driver.offline", "enabled": false, "threshold_s": 600, "priority": 4, "cooldown_s": 3600],
        ["type": "fuse.over_limit", "enabled": false, "threshold_s": 30, "priority": 5, "cooldown_s": 900],
        ["type": "control.not_following", "enabled": true, "threshold_s": 600, "priority": 4, "cooldown_s": 3600],
        ["type": "cloud.granted", "enabled": true, "priority": 3],
        ["type": "cloud.revoked", "enabled": true, "priority": 3],
        ["type": "agent.added", "enabled": true, "priority": 3],
        ["type": "agent.request", "enabled": true, "priority": 4],
        ["type": "agent.expiring", "enabled": true, "priority": 3],
        ["type": "approval.key.set", "enabled": true, "priority": 3],
        ["type": "owner.added", "enabled": true, "priority": 3],
        ["type": "car.which", "enabled": true, "priority": 3],
    ]

    private func notifyState() -> JSON {
        .object([("enabled", .bool(notifyOn)), ("events", .array(notifyRules))])
    }

    /// The PUT: each entry replaces the rule of its type whole; types not
    /// named keep what they had.
    private func putNotifyRules(_ body: JSON?) {
        if let on = body?["enabled"]?.bool { notifyOn = on }
        for e in body?["events"]?.array ?? [] {
            guard let type = e["type"]?.string else { continue }
            if let i = notifyRules.firstIndex(where: { $0["type"]?.string == type }) { notifyRules[i] = e } else { notifyRules.append(e) }
        }
    }

    /// The research choice as Core reports it.
    private func researchState(_ now: Double) -> JSON {
        let sent = researchSince.map { min(recordedDays, Int((now - $0) / 1_000)) } ?? 0
        var out: JSON = [
            "sharing": .bool(researchSharing), "allowed": .bool(researchAllowed),
            "endpoint": "https://research.ftw.energy/v1/episodes",
            "sent_episodes": .number(Double(sent)), "backfill_done": .bool(researchSharing && sent >= recordedDays),
            "deletes_pending": 0, "stop_deletes": .bool(researchSharing && researchStopDeletes),
        ]
        if keepsResearchAsked { out = out.setting("asked", .bool(researchAsked)) }
        if researchSharing { out = out.setting("research_id", "6f0d3c9a2b7e4d18a5c1f9e03b6d2a47") }
        return out
    }

    /// The owner's answer. Either one counts as asked; off forgets the days.
    private func setResearch(_ body: JSON?, nowMs: Double) -> (Int, JSON) {
        guard keepsResearch else { return (404, [:]) }
        if let researchFails { return (500, ["error": .string(researchFails)]) }
        guard let on = body?["sharing"]?.bool else { return (400, ["error": #"send {"sharing": true} or {"sharing": false}"#]) }
        researchAsked = true
        if on != researchSharing {
            researchSharing = on
            researchSince = on ? nowMs : nil
        }
        return (200, researchState(nowMs))
    }

    /// Away at a moment: the box is home again by itself once the return
    /// time has passed, and needs no timer for it.
    func isAway(_ now: Double) -> Bool {
        awayProfile && (awayUntilMs == 0 || now < awayUntilMs)
    }

    /// The consumption forecast as Core reports it, with the profile.
    private func loadModelState(_ now: Double) -> JSON {
        guard forecastsLoad else { return ["enabled": false] }
        let away = isAway(now)
        var out: JSON = [
            "enabled": true, "profile": .string(away ? "away" : "home"), "active_profile": .string(away ? "away" : "home"),
            "samples": 2_016, "mae_w": 212, "peak_w": 6_400, "quality": 0.82,
        ]
        if plansAway { out = out.setting("away_until_ms", .number(away ? awayUntilMs : 0)) }
        return out
    }

    /// Home, or Away until a time or with no end, as Core takes it: a
    /// time that has passed or lies more than a year ahead is refused.
    private func setProfile(_ body: JSON?, nowMs: Double) -> (Int, JSON) {
        guard forecastsLoad else { return (400, ["error": "loadmodel disabled"]) }
        let raw = body?["profile"]?.string ?? body?["mode"]?.string ?? ""
        guard raw == "home" || raw == "away" else { return (400, ["error": .string("unknown load profile: " + raw)]) }
        let until = plansAway ? (body?["until_ms"]?.number ?? 0) : 0
        if until != 0 {
            if raw != "away" { return (400, ["error": "until_ms goes with the away profile"]) }
            if until <= nowMs { return (400, ["error": "until_ms must be in the future"]) }
            if until - nowMs > 365 * 86_400_000 { return (400, ["error": "until_ms must be within a year"]) }
        }
        if let awayFails { return (500, ["error": .string("persist failed: " + awayFails)]) }
        awayProfile = raw == "away"
        awayUntilMs = awayProfile ? until : 0
        var out: JSON = ["status": "ok", "profile": .string(raw)]
        if plansAway { out = out.setting("away_until_ms", .number(awayUntilMs)) }
        return (200, out)
    }

    private func cloudConsentState() -> JSON {
        [
            "state": .string(cloudCopyOn ? "on" : "off"), "connected": true,
            "cloudPolicy": .string(CloudConsent.policy), "cloudTermsAccepted": .bool(cloudTermsAccepted),
            "statisticsPolicy": .string(CloudConsent.statsPolicy),
            "statisticsActive": .bool(statisticsOn), "statisticsReady": .bool(statisticsAvailable),
        ]
    }

    private func answer(_ method: String, _ pattern: String, _ itemID: String?, _ query: [String: String], _ body: JSON?) -> (Int, JSON) {
        let now = scheduler.nowMs
        switch (method, pattern) {
        case ("GET", "/api/cloud/stats-policy"):
            return (200, ["policy": .string(CloudConsent.statsPolicy), "cloud_policy": .string(CloudConsent.policy), "cloud_includes_statistics": true, "available": .bool(statisticsAvailable)])
        case ("GET", "/api/cloud"):
            return (200, cloudConsentState())
        case ("POST", "/api/cloud/grant"):
            guard body?["policy"]?.string == CloudConsent.policy else { return (400, ["code": "E_UNAVAILABLE"]) }
            cloudCopyOn = true
            cloudTermsAccepted = true
            statisticsOn = true
            return (200, cloudConsentState())
        case ("POST", "/api/cloud/stats"):
            guard statisticsAvailable, body?["policy"]?.string == CloudConsent.statsPolicy else {
                return (409, ["code": "E_UNAVAILABLE"])
            }
            statisticsOn = true
            return (200, cloudConsentState())
        case ("DELETE", "/api/cloud/stats"):
            guard !cloudTermsAccepted else { return (409, ["code": "E_UNAVAILABLE"]) }
            statisticsOn = false
            return (200, cloudConsentState())
        case ("DELETE", "/api/cloud"), ("DELETE", "/api/cloud/grant"):
            cloudCopyOn = false
            cloudTermsAccepted = false
            statisticsOn = false
            return (200, cloudConsentState())
        case ("GET", "/api/version/check"):
            return update.check()
        case ("GET", "/api/version/update/status"):
            return update.statusAnswer()
        case ("POST", "/api/version/update"):
            return update.start(body, scheduler: scheduler) { [weak self] ms, boot in self?.restartForUpdate(ms, boot: boot) }
        case ("GET", "/api/components"):
            return update.components()
        case ("GET", "/api/notifications/rules"):
            return (200, notifyState())
        case ("PUT", "/api/notifications/rules"):
            putNotifyRules(body)
            return (200, notifyState())
        case ("GET", "/api/status"):
            let perPhase = house.gridW / 3
            return (200, [
                "grid_w": .number(house.gridW), "pv_w": .number(house.pvW), "bat_w": .number(house.batteryW),
                "load_w": .number(house.baseLoadW),
                "energy": ["today": [
                    "import_wh": .number(house.todayImportWh), "export_wh": .number(house.todayExportWh),
                    "pv_wh": .number(house.todayPVWh), "load_wh": .number(house.todayLoadWh),
                    "bat_charged_wh": .number(house.todayChargedWh), "bat_discharged_wh": .number(house.todayDischargedWh),
                ]],
                "drivers": [
                    "sdm630": ["status": "ok", "meter_w": .number(house.gridW)],
                    "sungrow": ["status": "ok", "pv_w": .number((house.pvW * 0.62).rounded()), "bat_w": .number(house.batteryW), "bat_soc": .number(house.socFraction)],
                    "fronius": ["status": "ok", "pv_w": .number(house.pvW - (house.pvW * 0.62).rounded())],
                    "easee": ["status": "ok", "ev_w": .number(house.evWatts)],
                ],
                "fuse": ["max_amps": .number(house.fuseAmps), "phases": 3, "voltage": 230],
                "phase_amps": .array((0..<3).map { .number(((perPhase + Double($0) * 90) / 230 * 10).rounded() / 10) }),
                "phase_powers": .array((0..<3).map { .number((perPhase + Double($0) * 90).rounded()) }),
                "control_feedback": .array(controlFeedback(now)),
                "plan_now": offPlan ? [
                    "status": "off_plan", "why": "less_solar", "since_ms": .number(now - 240_000),
                    "battery_w": -1231, "planned_battery_w": 2595, "pv_w": -1392, "planned_pv_w": -3814,
                    "load_w": 1230, "planned_load_w": 1219, "ev_w": 0, "planned_ev_w": 0,
                ] : .null,
            ])
        case ("GET", "/api/control/journal"):
            return keepsJournal ? (200, journalJSON(nowMs: now, query: query)) : (404, [:])
        case ("GET", "/api/research/share"):
            return keepsResearch ? (200, researchState(now)) : (404, [:])
        case ("POST", "/api/research/share"):
            return setResearch(body, nowMs: now)
        case ("GET", "/api/loadmodel"):
            return (200, loadModelState(now))
        case ("POST", "/api/loadmodel/profile"):
            return setProfile(body, nowMs: now)
        case ("GET", "/api/energy/daily"):
            return dailyEnergy(query: query, nowMs: now)
        case ("GET", "/api/energy/peaks"):
            return peaksAnswer(query: query, nowMs: now)
        case ("GET", "/api/savings/daily"):
            if readsMonths, let raw = query["month"] {
                return savingsMonth(raw, nowMs: now)
            }
            let days = max(1, min(90, Int(query["days"] ?? "7") ?? 7))
            return (200, savingsAnswer(days: days, nowMs: now))
        case ("GET", "/api/savings/night"):
            return (200, nightAnswer())
        case ("GET", "/api/loadpoints"):
            return (200, ["enabled": true, "loadpoints": [loadpointJSON()]])
        case ("GET", "/api/cars"):
            // A box from before cars has no such route.
            if carReadsFail { return (503, ["code": "E_UNAVAILABLE"]) }
            return cars == nil ? (404, [:]) : (200, carsJSON())
        case ("GET", "/api/planner/prefs"):
            let mapped = house.batteryExport == "allowed" ? "planner_arbitrage" : "planner_passive_arbitrage"
            return (200, [
                "forecast_trust": .string(house.safetyK <= 0.25 ? "bold" : house.safetyK < 1.5 ? "balanced" : "cautious"),
                "battery_export": .string(house.batteryExport),
                "safety_k": .number(house.safetyK),
                "mapped_k": .number(house.safetyK),
                "mapped_mode": .string(mapped),
            ])
        case ("GET", "/api/energy/history"):
            let until = min(now, Double(query["until"] ?? "") ?? now)
            let since = Double(query["since"] ?? "") ?? until - 86_400_000
            return (200, ["scope": "system", "since_ms": .number(since), "until_ms": .number(until), "truncated": false, "points": .array(carEnergyRows(sinceMs: since, untilMs: until, bucketMs: Self.bucketMs(query["bucket"])))])
        case ("GET", "/api/mpc/plan"):
            var plan: JSON = ["actions": .array(mpcActions())]
            // The planner's own reckoning: its cost and the same hours with
            // no battery, imports at the price and exports at the spot.
            let steps = house.plan(nowMs: now)
            func cost(_ grid: (SimulatedHouse.Step) -> Double) -> Double {
                steps.reduce(0) { sum, s in
                    let kWh = grid(s) / 1000 * s.durationMs / 3_600_000
                    return sum + kWh * (kWh >= 0 ? s.priceMinor : s.priceMinor * 0.6)
                }
            }
            plan = plan.setting("total_cost_ore", .number(cost { $0.gridW }.rounded()))
                .setting("initial_soc", .number(house.socFraction))
                .setting("baselines", ["no_battery_ore": .number(cost { $0.gridW - $0.batteryW }.rounded())])
            if let p = house.carPlan(now) { plan = plan.setting("loadpoint_shortfall_wh", ["garage": .number(p.shortfallWh)]) }
            return (200, ["plan": plan, "meta": ["replanning": false, "outdated": false]])
        case ("POST", "/api/loadpoints/{id}/vehicle"):
            if let wh = body?["capacity_wh"]?.number, wh >= 1_000 { house.carCapacityWh = wh }
            return (200, ["ok": true])
        case ("PUT", "/api/loadpoints/{id}/schedule"):
            // The household clock when sent, else the UTC minute read on
            // today's date: what Core does.
            lastScheduleBody = body
            let today = Date(timeIntervalSince1970: now / 1000)
            let fromUTC = EVText.clockFromUTC(Int(body?["time_of_day_min_utc"]?.number ?? 300), at: today, zone: house.timeZone)
            let clock = readsHouseholdClock ? body?["time_of_day_min"]?.number.map { Int($0) } ?? fromUTC : fromUTC
            house.schedule = (
                body?["soc"]?.number ?? 0.8,
                clock,
                body?["recurring"]?.bool ?? false,
                Int(body?["days"]?.number ?? 0),
                body?["surplus_unlock_bat_soc"]?.number ?? 0
            )
            replan()
            return (200, ["ok": true])
        case ("DELETE", "/api/loadpoints/{id}/schedule"):
            house.schedule = nil
            replan()
            return (200, ["ok": true])
        default:
            return (404, [:])
        }
    }

    func loadpointJSON() -> JSON {
        let h = house
        let now = scheduler.nowMs
        // A car that reports counts as the car's word for five minutes, as
        // in Core; after that its report is shown, dated, and FTW estimates.
        var socSource = h.carSocSource
        if let at = h.carReportedAtMs, socSource == "vehicle", now - at > 5 * 60_000 { socSource = "inferred" }
        var lp: JSON = [
            "id": "garage",
            "driver_name": "easee",
            "plugged_in": .bool(h.carPluggedIn),
            "vehicle_capacity_wh": .number(h.carCapacityWh),
            "capacity_source": "user",
            "soc_retention": "session",
            "current_soc": .number(h.carSocFraction),
            "soc_source": .string(h.carPluggedIn ? socSource : ""),
            "current_power_w": .number(h.evWatts),
            "delivered_wh_session": .number(h.sessionWh),
            "min_charge_w": 4_140,
            "max_charge_w": 11_000,
            "phases": 3,
            "voltage_v": 230,
            "manual_active": .bool(h.manualHoldW != nil),
            "manual_restore_unconfirmed": .bool(h.manualRestoreUnconfirmed),
            "manual_charge_w": h.manualHoldW.map { .number($0) } ?? .null,
            "manual_max_hold_s": saysHoldEnd ? .number(Double(maxManualHoldS)) : .null,
            "surplus_only": .bool(h.surplusOnly),
            "charger": ["known": true, "available": true, "updated_at_ms": .number(scheduler.nowMs - 2_000)],
            "plan_pending": .bool(replanning != nil),
            "plan_outdated": .bool(replanning != nil),
            "commanded_known": true,
            "commanded_w": .number(h.evWatts),
            "commanded_reason": "",
            "battery_boost": [
                "active": .bool(h.boostUntilMs != nil),
                "expires_at_ms": h.boostUntilMs.map { .number($0) } ?? .null,
                "min_battery_soc": .number(h.boostReserve),
                "stop_reason": .string(h.lastBoostStop ?? ""),
            ],
        ]
        if let at = h.carReportedAtMs, h.carPluggedIn {
            let age = max(0, (now - at) / 1000).rounded()
            lp = lp.setting("vehicle_driver", "demo_car")
            lp = lp.setting("vehicle_soc", .number(h.carSocFraction))
            lp = lp.setting("vehicle_soc_age_s", .number(age))
            lp = lp.setting("vehicle_stale", .bool(age > 15 * 60))
        }
        if let manual = h.manualHoldW {
            let since = h.manualSinceMs ?? now
            let state: String
            if manual == 0 {
                state = "paused"
            } else if h.evWatts > 100 {
                state = "charging"
            } else if !h.holdActing {
                state = now - since < h.chargerRampMs / 2 ? "sent" : "accepted"
            } else {
                state = "not_drawing"
            }
            lp = lp.setting("manual", [
                "active": true,
                "state": .string(state),
                "requested_w": .number(manual),
                "requested_a": .number((manual / 690).rounded()),
                "started_at_ms": .number(since),
                "expires_at_ms": saysHoldEnd ? (h.manualUntilMs.map { .number($0) } ?? .null) : .null,
            ])
        }
        if let s = h.schedule {
            var schedule: JSON = [
                "soc": .number(s.socFraction),
                // Today's UTC minute of the household clock, as Core answers.
                "time_of_day_min_utc": .number(Double(EVText.minuteUTC(clock: s.clockMin, at: Date(timeIntervalSince1970: now / 1000), zone: h.timeZone))),
                "recurring": .bool(s.recurring), "days": .number(Double(s.days)), "surplus_unlock_bat_soc": .number(s.surplusUnlock),
            ]
            if readsHouseholdClock { schedule = schedule.setting("time_of_day_min", .number(Double(s.clockMin))) }
            lp = lp.setting("schedule", schedule)
            lp = lp.setting("target_soc", .number(s.socFraction))
            if let deadline = h.deadlineMs(now) {
                lp = lp.setting("target_time", .string(ISO8601DateFormatter().string(from: Date(timeIntervalSince1970: deadline / 1000))))
            }
        }
        let windows = h.carWindows(now)
        if replanning == nil, let p = windows.first {
            lp = lp.setting("plan_windows", .array(windows.map { ["start_ms": .number($0.startMs.rounded()), "end_ms": .number($0.endMs.rounded()), "wh": .number($0.wh)] }))
            lp = lp.setting("plan_next_start_ms", .number(p.startMs.rounded()))
            lp = lp.setting("plan_next_end_ms", .number(p.endMs.rounded()))
            lp = lp.setting("plan_total_wh", .number(windows.map(\.wh).reduce(0, +)))
        } else {
            lp = lp.setting("plan_windows", [])
        }
        return chargerCarJSON(lp)
    }

    // MARK: Frames out

    /// The box restarts for an update: away for `ms`, then back on the
    /// version its updater left, with a new uptime.
    func restartForUpdate(_ ms: Double, boot: @escaping @MainActor () -> Void) {
        telemetry?.cancel()
        telemetry = nil
        subscription = nil
        down = true
        let back: @MainActor () -> Void = { [weak self] in
            guard let self else { return }
            boot()
            self.bootedAtMs = self.scheduler.nowMs
            self.down = false
        }
        if let onRestart { onRestart(ms, back) } else { scheduler.after(ms, back) }
    }

    private func refuse(_ id: UInt32?, _ code: String, _ args: [(String, CBOR)]) {
        sendBulk(Envelope(t: "error", id: id, b: .map([("code", .text(code)), ("retryable", .bool(Contract.isRetryable(code))), ("args", .map(args))])))
    }

    private func respond(_ id: UInt32?, status: Int, json: JSON) {
        let body = json.encoded()
        sendBulk(Envelope(t: "api.head", id: id, b: .map([("status", .int(status)), ("headers", .map([("content-type", .text("application/json"))])), ("len", .int(body.count))])))
        var seq = 0
        var at = 0
        while at < body.count {
            let end = min(body.count, at + 12_288)
            sendBulk(Envelope(t: "api.chunk", id: id, b: .map([("seq", .int(seq)), ("data", .bytes(Array(body[at..<end])))])))
            seq += 1
            at = end
        }
        sendBulk(Envelope(t: "api.end", id: id, b: .map([("bytes", .int(body.count)), ("truncated", .bool(false))])))
    }

    private func sendBulk(_ env: Envelope) {
        guard let frame = try? Frame.encodeBulk(envelope: env) else { return }
        send?(frame)
    }

    private func sendControl(_ env: Envelope) {
        guard let frame = try? Frame.encode(lane: Frame.laneControl, envelope: env, bucket: subscription?.bucket ?? 512) else { return }
        send?(frame)
    }
}

/// A carrier that reaches a `SimulatedBox` in this process, with latency.
/// Used by the demo; the relay and Noise are not involved, because there is
/// nothing to hide from.
@MainActor
public final class LoopbackCarrier: Carrier {
    public let kind: CarrierKind = .relay
    public private(set) var status: CarrierStatus = .connecting
    private let box: SimulatedBox
    private let scheduler: Scheduler
    private let latencyMs: Double
    private var closed = false
    private var onFrame: @MainActor (Bytes) -> Void = { _ in }
    private var onStatus: @MainActor (CarrierStatus) -> Void = { _ in }
    // Frames in flight, oldest first. A real socket keeps order; timers
    // with the same delay need not fire in order, so each timer delivers
    // the oldest frame rather than its own.
    private var toApp: [Bytes] = []
    private var toBox: [Bytes] = []
    /// The box is away for a restart.
    private var restarting = false

    public init(box: SimulatedBox, scheduler: Scheduler, latencyMs: Double = 120) {
        self.box = box
        self.scheduler = scheduler
        self.latencyMs = latencyMs
        box.send = { [weak self] frame in
            guard let self, !self.restarting else { return }
            self.toApp.append(frame)
            self.scheduler.after(self.latencyMs) { [weak self] in
                guard let self, !self.closed, !self.restarting, !self.toApp.isEmpty else { return }
                self.onFrame(self.toApp.removeFirst())
            }
        }
        box.onRestart = { [weak self] ms, back in self?.restart(offMs: ms, back: back) }
        scheduler.after(latencyMs) { [weak self] in
            guard let self, !self.closed else { return }
            self.status = .open(sinceMs: scheduler.nowMs)
            self.onStatus(self.status)
        }
    }

    public func setHandlers(onFrame: @escaping @MainActor (Bytes) -> Void, onStatus: @escaping @MainActor (CarrierStatus) -> Void) {
        self.onFrame = onFrame
        self.onStatus = onStatus
    }

    @discardableResult
    public func send(_ frame: Bytes) -> Bool {
        guard status.isOpen, !closed else { return false }
        toBox.append(frame)
        scheduler.after(latencyMs) { [weak self] in
            guard let self, !self.closed, !self.toBox.isEmpty else { return }
            self.box.receive(self.toBox.removeFirst())
        }
        return true
    }

    /// The box restarts: the socket goes and comes back, as a real carrier
    /// reconnects inside itself and keeps its handlers.
    func restart(offMs: Double, back: @escaping @MainActor () -> Void) {
        guard !closed else { return }
        restarting = true
        toApp.removeAll()
        toBox.removeAll()
        status = .closed(reason: "box restarting", retryable: true)
        onStatus(status)
        scheduler.after(offMs) { [weak self] in
            guard let self, !self.closed else { return }
            back()
            self.restarting = false
            self.status = .open(sinceMs: self.scheduler.nowMs)
            self.onStatus(self.status)
        }
    }

    /// Pull to refresh in the demo: the house moves on a second.
    public func wake() {
        box.tick()
    }

    /// The box goes away, as the phone sees it.
    public func drop() {
        guard !closed else { return }
        closed = true
        box.stop()
        status = .closed(reason: "gone", retryable: true)
        onStatus(status)
    }

    public func close(reason: String) {
        if closed { return }
        closed = true
        box.stop()
        status = .closed(reason: reason, retryable: false)
    }
}

extension SimulatedBox {
    /// The demo as `AppModel` takes it: a fresh simulated home behind a
    /// loopback carrier, a car just plugged in, and a box and charger that
    /// take a moment to answer, as real ones do.
    public static func loopback(_ scheduler: Scheduler) -> Carrier {
        let box = SimulatedBox(scheduler: scheduler)
        box.access.seed()
        box.resultDelayMs = 900
        box.house.chargerRampMs = 4_000
        #if DEBUG
        // For UI tests that look while a command waits: `-FTWDemoResultDelayMs
        // 2500` answers later than XCTest's wait for the app to settle.
        if UserDefaults.standard.object(forKey: "FTWDemoResultDelayMs") != nil { box.resultDelayMs = UserDefaults.standard.double(forKey: "FTWDemoResultDelayMs") }
        // For the update's pictures: `-FTWDemoUpdate current`, `failed`,
        // `fails`, `storedData`, `notReady`, `askFirst`, `docker` or
        // `homeAssistant`. With none, a newer version waits.
        switch UserDefaults.standard.string(forKey: "FTWDemoUpdate") {
        case "current"?: box.update.latest = box.update.current
        case "failed"?: box.update.lastFailed = box.update.latest
        case "fails"?: box.update.failsToStart = true
        case "storedData"?: box.update.fullBackupRequired = true
        case "notReady"?: box.update.installReady = false
        case "askFirst"?: box.update.checkNeedsStepUp = true
        case "docker"?: box.update.install = .docker
        case "homeAssistant"?: box.update.install = .homeAssistant
        default: break
        }
        // For the removal test: `-FTWDemoAccess grok` adds the four Grok
        // grants a tester was left with, and `-FTWDemoAccessDelayMs 600`
        // answers about agents as late as a box behind FTW Cloud.
        switch UserDefaults.standard.string(forKey: "FTWDemoAccess") {
        case "grok": box.access.seedGrokTries()
        // Claude asks to test the battery; with "refused" the box then says no.
        case "selftest": box.access.seedSelfTestRequest()
        case "refused": box.access.seedSelfTestRequest(); box.access.refuseRunning = "E_UNAVAILABLE"
        default: break
        }
        if UserDefaults.standard.object(forKey: "FTWDemoAccessDelayMs") != nil { box.accessDelayMs = UserDefaults.standard.double(forKey: "FTWDemoAccessDelayMs") }
        // For screenshots: `-FTWDemoCar unplugged` and the like.
        if let name = UserDefaults.standard.string(forKey: "FTWDemoCar"), let car = DemoCar(rawValue: name) {
            car.apply(to: box.house, nowMs: scheduler.nowMs)
        }
        // For screenshots of what the battery sells: `-FTWDemoExport YES`
        // lets it sell when that pays, as the mode sheet's switch does.
        if UserDefaults.standard.bool(forKey: "FTWDemoExport") {
            box.house.batteryExport = "allowed"
            box.house.modeKey = "planner_arbitrage"
        }
        // `-FTWDemoNotFollowing YES`: the battery does the opposite of
        // what FTW asked, as xorath's did on 5 Nov 2026.
        if UserDefaults.standard.bool(forKey: "FTWDemoNotFollowing") { box.batteryNotFollowing = true }
        if UserDefaults.standard.bool(forKey: "FTWDemoOffPlan") { box.offPlan = true }
        // `-FTWDemoBatteryLimit learned`, `reported` or `standby`.
        box.batteryLimit = UserDefaults.standard.string(forKey: "FTWDemoBatteryLimit").flatMap(DemoBatteryLimit.init)
        // `-FTWDemoChargerUnconfirmed YES`: the box lost sight of the charger
        // during Charge now and waits for a choice.
        if UserDefaults.standard.bool(forKey: "FTWDemoChargerUnconfirmed") {
            box.house.manualHoldW = 0
            box.house.manualRestoreUnconfirmed = true
        }
        #endif
        // The demo is a Core that keeps cars, with one car on the charger.
        // For screenshots: `-FTWDemoCars two`, or `old` for a box from
        // before cars.
        (UserDefaults.standard.string(forKey: "FTWDemoCars").flatMap(DemoCars.init) ?? .one).apply(to: box, nowMs: scheduler.nowMs)
        #if DEBUG
        // For recordings: `-FTWDemoGap YES` holds a tile back for 2 s.
        if UserDefaults.standard.bool(forKey: "FTWDemoGap") { box.holdTileMs = 2_000 }
        if let state = UserDefaults.standard.string(forKey: "FTWDemoHistory") {
            box.historyOnlyMissing = state == "empty"
            box.historyUnavailable = state == "unavailable"
            if state == "waiting" { box.holdTileMs = 15_000 }
        }
        // For the grid widget: `-FTWDemoSunny YES` makes today a long
        // summer's day that sells more than it buys, and
        // `-FTWDemoPartial YES` leaves a fifth of it unpriced. For the
        // savings: `-FTWDemoHomeUnknown 0.62` has the box know the home's
        // use for that share of each day.
        if UserDefaults.standard.bool(forKey: "FTWDemoSunny") { box.house.sunny = true }
        if UserDefaults.standard.bool(forKey: "FTWDemoPartial") { box.pricedShare = 0.8 }
        if UserDefaults.standard.object(forKey: "FTWDemoHomeUnknown") != nil { box.homeKnownShare = UserDefaults.standard.double(forKey: "FTWDemoHomeUnknown") }
        // For the plan's pictures: `-FTWDemoUnpublished YES` holds
        // tomorrow's prices back, and `-FTWDemoSafetyK 0.6` starts on
        // another planning style.
        if UserDefaults.standard.bool(forKey: "FTWDemoUnpublished") { box.publishHour = 24 }
        if UserDefaults.standard.object(forKey: "FTWDemoSafetyK") != nil { box.house.safetyK = UserDefaults.standard.double(forKey: "FTWDemoSafetyK") }
        // For the live chart's pictures: `-FTWDemoBatteryW 450` holds the
        // battery near 450 W, charging, with a few watts of noise.
        if UserDefaults.standard.object(forKey: "FTWDemoBatteryW") != nil { box.house.heldBatteryW = UserDefaults.standard.double(forKey: "FTWDemoBatteryW") }
        // For recordings of light and its decay: `-FTWDemoQuiet 8` keeps
        // the box quiet for 8 s in every 16, so Now goes from live to quiet
        // and back.
        let quiet = UserDefaults.standard.double(forKey: "FTWDemoQuiet")
        if quiet > 0 {
            func flip() {
                box.mute.toggle()
                scheduler.after(quiet * 1_000) { flip() }
            }
            scheduler.after(quiet * 1_000) { flip() }
        }
        #endif
        current = box
        let carrier = LoopbackCarrier(box: box, scheduler: scheduler)
        #if DEBUG
        // For pictures of a box that goes away: `-FTWDemoBoxAway YES`
        // streams for three seconds and sends no history, then goes. FTW
        // Cloud's copy (`SimulatedCloud`) holds its signed tiles of the 48
        // hours before.
        if UserDefaults.standard.bool(forKey: "FTWDemoBoxAway") {
            let cloud = SimulatedCloud(box: box, scheduler: scheduler)
            box.linkedToCloud = true
            box.cloudKey = cloud.pk
            box.answersHistory = false
            scheduler.after(3_000) { [weak carrier] in
                cloud.awayAtMs = scheduler.nowMs
                carrier?.drop()
            }
        }
        #endif
        return carrier
    }

    /// Plug the demo car in or out.
    public func setCarPluggedIn(_ on: Bool) {
        if on { house.plugIn() } else { house.unplug() }
        carCable(pluggedIn: on)
        replan()
    }

    /// The charger's share of the plan, as Core puts it on the plan it
    /// sends. A box that keeps no cars names none.
    func planCharger(nowMs: Double) -> PlanCharger {
        let pending = replanning != nil
        var car = PlanCharger(id: "garage", carId: pluggedCarID, pluggedIn: house.carPluggedIn, pending: pending, outdated: pending, goalRev: goalRev, windows: [], totalWh: 0)
        let windows = house.carWindows(nowMs)
        if let p = house.carPlan(nowMs), !windows.isEmpty {
            car.windows = windows.map { Loadpoint.Window(fromMs: $0.startMs.rounded(), toMs: $0.endMs.rounded(), peakW: nil, energyWh: $0.wh) }
            car.totalWh = windows.map(\.wh).reduce(0, +)
            car.shortfallWh = pending ? nil : p.shortfallWh
            if slotsInPlan { (car.slots, car.costMinor, car.socEstimate) = carSlots(windows) }
        }
        return car
    }

    /// The car's windows slot by slot, as srcfl/ftw#2185 sends them: a run
    /// of quarters with the same power and the same share bought is one
    /// slot, and only slots with power come. The site's own power is the
    /// demo's spare sun, in steps of half a kilowatt; what it costs is the
    /// grid at the import price and own power at the demo's export price,
    /// six tenths of it. The level rides along while the box knows the
    /// car's level and size.
    func carSlots(_ windows: [(startMs: Double, endMs: Double, wh: Double)]) -> ([PlanCharger.Slot], Double, Bool) {
        let quarter = 900_000.0
        let estimate = house.carSocSource != "assumed" && house.carCapacityWh > 0
        var level = house.carSocFraction * 1000
        var slots = [PlanCharger.Slot]()
        var cost = 0.0
        for w in windows where w.endMs > w.startMs && w.wh > 0 {
            let power = (w.wh / ((w.endMs - w.startMs) / 3_600_000)).rounded()
            var t = w.startMs
            while t < w.endMs {
                let end = min(w.endMs, ((t / quarter).rounded(.down) + 1) * quarter)
                let mid = (t + end) / 2
                let spare = ((max(0, -house.pvAt(mid) - house.baseLoadAt(mid))) / 500).rounded(.down) * 500
                let grid = max(0, power - spare)
                let hours = (end - t) / 3_600_000
                let price = house.priceAt(mid)
                cost += grid * hours / 1000 * price + (power - grid) * hours / 1000 * price * 0.6
                level = min(1000, level + power * hours * SimulatedHouse.chargeEfficiency / house.carCapacityWh * 1000)
                if var last = slots.last, last.endMs == t, last.w == power, last.gridW == grid {
                    last.durationMs = end - last.startMs
                    last.socPermille = estimate ? level.rounded() : nil
                    slots[slots.count - 1] = last
                } else {
                    slots.append(PlanCharger.Slot(startMs: t.rounded(), durationMs: (end - t).rounded(), w: power, gridW: grid, socPermille: estimate ? level.rounded() : nil))
                }
                t = end
            }
        }
        return (slots, cost.rounded(), estimate)
    }

    /// Moves when the goal or solar-only choice does, as Core's does.
    var goalRev: UInt32 {
        let s = house.schedule
        let text = "\(s.map { "\($0.socFraction) \($0.clockMin) \($0.recurring) \($0.days)" } ?? "-") \(house.surplusOnly)"
        return text.utf8.reduce(2_166_136_261) { ($0 ^ UInt32($1)) &* 16_777_619 }
    }

    /// Something the plan depends on changed: the box replans, saying so
    /// meanwhile. A box that pushes sends the plan when the replan starts,
    /// pending, and again when the new one is made.
    public func replan() {
        replanning?.cancel()
        replanning = scheduler.after(replanMs) { [weak self] in
            guard let self else { return }
            self.replanning = nil
            self.house.planRev += 1
            self.pushPlan()
        }
        pushPlan()
    }

    private func pushPlan() {
        guard pushesPlan, subscription != nil else { return }
        sendBulk(Envelope(t: "plan", b: sessionPlan().wire))
    }
}

/// The car situations the demo can open in, so each screen of the car view
/// can be shown without a box.
public enum DemoCar: String, CaseIterable, Sendable {
    /// Plugged in, unread: FTW assumes 20 %. The default.
    case assumed
    case unplugged
    /// A level someone gave FTW, charging since.
    case estimated
    /// A car that reports its own level, just now.
    case car
    /// A car that last reported 40 minutes ago.
    case carOld
    /// A goal the night is too short for.
    case late
    /// No goal yet.
    case noGoal
    /// Erik's car on 31 Oct 2026: 22 % toward 100 % by Sunday 17:00,
    /// topped up for a quarter now and charged in the night.
    case steps
    /// Charge now running.
    case charging

    @MainActor
    public func apply(to h: SimulatedHouse, nowMs: Double) {
        switch self {
        case .assumed: break
        case .unplugged: h.unplug()
        case .estimated:
            h.carSocFraction = 0.46
            h.carSocSource = "inferred"
        case .car:
            h.carReportedAtMs = nowMs - 40_000
            h.carSocFraction = 0.64
            h.carSocSource = "vehicle"
        case .carOld:
            h.carReportedAtMs = nowMs - 40 * 60_000
            h.carSocFraction = 0.58
            h.carSocSource = "vehicle"
        case .late:
            h.carSocFraction = 0.35
            h.carSocSource = "inferred"
            h.schedule = (0.8, 3 * 60, true, 0, 0)
        case .noGoal:
            h.schedule = nil
        case .steps:
            h.carSocFraction = 0.22
            h.carSocSource = "inferred"
            h.schedule = (1, 17 * 60, false, 1 << 6, 0)
            h.carTopUpAtMs = ((nowMs / 900_000).rounded(.down) + 1) * 900_000
        case .charging:
            h.carSocFraction = 0.46
            h.carSocSource = "inferred"
            h.manualHoldW = 11_000
        }
    }
}
