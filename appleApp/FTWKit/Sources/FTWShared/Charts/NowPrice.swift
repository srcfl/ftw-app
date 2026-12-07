import Foundation

/// Now's price card (HannesB's design, Fredrik 5 Dec 2026): the price over
/// a day of quarters as a staircase from zero, the plan's battery runs in a
/// band over it, the hours under it with now marked, and what a finger
/// reads on each quarter. Worked out once per minute or per plan, so a
/// finger costs a subscript. A view only maps it to its size.
///
/// The day runs from midnight to midnight, as HannesB's code draws it
/// (`mk11` in nu.dc.html), today or tomorrow. The past keeps its prices
/// faint; only the hours ahead take the plan's colours, since what the
/// battery did is history, not plan.
public struct NowPrice: Equatable, Sendable {
    public static let quarterMs: Double = 15 * 60_000
    public static let count = 96

    /// Eight quarters in a row and their mean.
    public struct Cheapest: Equatable, Sendable {
        public let first: Int
        public let mean: Double
    }

    /// The day line's range and the grid lines it draws.
    public struct DayRange: Equatable, Sendable {
        public let lo: Double
        public let hi: Double

        public init(known: [Double]) {
            guard let a = known.min(), let b = known.max() else { lo = 0; hi = 100; return }
            // From 50 under the day's lowest price, rounded down to ten, over at least 200 öre.
            lo = ((a - 50) / 10).rounded(.down) * 10
            hi = max(lo + 200, ((b + 10) / 50).rounded(.up) * 50)
        }

        /// 0 at the foot, 1 at the top.
        public func fraction(_ v: Double) -> Double { hi > lo ? (v - lo) / (hi - lo) : 0 }

        /// A line at every round 100 between the foot and the top, neither included.
        public var lines: [Double] {
            let first = (lo / 100).rounded(.down) * 100 + 100
            return stride(from: first, to: hi, by: 100).filter { $0 > lo + 8 && $0 < hi - 8 }
        }
    }

    /// What a finger reads on one quarter.
    public struct Quarter: Equatable, Sendable {
        /// "12:15–12:30".
        public let range: String
        /// "103", in whole öre as the header writes it; nil before the
        /// market priced it.
        public let price: String?
        /// What the plan does then, with the battery's power: "Discharges
        /// 3.4 kW". Empty for a quarter gone by, or where the plan does
        /// nothing.
        public let doing: String
    }

    public let grid: SlotGrid
    public let nowMs: Double
    /// The quarter running now.
    public let nowIndex: Int
    /// The price per quarter in minor units; nil before the market priced it.
    public let minor: [Double?]
    /// Its ink, by thirds of the window's range: the dearer, the stronger.
    public let thirds: [PriceChart.Third?]
    /// What the plan does per quarter, for the staircase's colour: the
    /// battery stores, gives or sells, else the car charges. Nil for a
    /// quarter gone by and where the plan does neither.
    public let planned: [PriceChart.Planned?]
    /// What the battery does per quarter from now on, for the band.
    public let battery: [PlanStrip.Battery?]
    public let batteryRuns: [PlanStrip.Run<PlanStrip.Battery>]
    /// Stretches the market has not priced yet: hatched, never a level.
    public let pending: [PlanStrip.Run<Bool>]
    /// Zero at the foot and a round top (`PriceScale`).
    public let scale: PriceScale
    /// The day line's own range, as the drawing's `mk11` sets it: from
    /// the cheapest quarter less 20, rounded down to 50, to the dearest
    /// plus 10, rounded up to 50. It does not start at zero.
    public let range: DayRange
    /// The cheapest two hours from now (from midnight tomorrow), as the
    /// first quarter of eight and their mean; nil when fewer are priced.
    public let cheapest: Cheapest?
    /// The battery's runs and the car's windows from now on, each with the
    /// three figures the card under the price shows.
    public let passes: [PlanPass]
    /// Local hours every six: "00", "06", "12", "18", and "24" where the
    /// window ends at midnight.
    public let ticks: [PlanStrip.Tick]
    /// Quarters that give a light impact under a finger: now, both ends,
    /// the window's dearest and cheapest.
    public let landmarks: Set<Int>
    public let quarters: [Quarter]
    /// "PLANNED 14:05" for a plan kept from an earlier launch, "OLD PLAN ·
    /// 14:05"; nil for a plan made now.
    public let kicker: String?
    /// The plan is old, the box could not plan, or it has not answered:
    /// every plan mark in ink.
    public let grey: Bool
    public let currency: String

    /// The card shows today; tomorrow has no "now".
    public let live: Bool

    /// The price now.
    public var nowMinor: Double? { live && minor.indices.contains(nowIndex) ? minor[nowIndex] : nil }

    /// The pass a tap chose, else the battery's run under way or next.
    public func pass(_ id: String?) -> PlanPass? {
        passes.first { $0.id == id } ?? PlanPass.opening(passes)
    }

    /// The quarters whose plan marks a change moved: the battery's band or
    /// the steps' colour. None when the two cards are not the same day.
    public func moved(from old: NowPrice) -> [Int] {
        guard old.grid == grid else { return [] }
        return (0..<Self.count).filter { old.battery[$0] != battery[$0] || old.planned[$0] != planned[$0] }
    }

    /// The day the card shows: midnight to midnight, today or the day
    /// after (`dayOffset` 1), always 96 quarters.
    public static func window(nowMs: Double, clock: ZoneClock, dayOffset: Int = 0) -> (fromMs: Double, toMs: Double) {
        let cal = clock.calendar
        let today = cal.startOfDay(for: Date(timeIntervalSince1970: nowMs / 1000))
        let from = cal.date(byAdding: .day, value: dayOffset, to: today) ?? today
        let fromMs = from.timeIntervalSince1970 * 1000
        return (fromMs, fromMs + Double(count) * quarterMs)
    }

    /// The card at the moment's minute, from the prices this phone chose
    /// to show (else the ones under the plan) and the plan the moment was
    /// read from.
    public static func build(_ entry: PlanEntry?, moment: PlanGlance.Moment, prices shown: [PriceSlot]?, currency given: String? = nil, dayOffset: Int = 0) -> NowPrice {
        let clock = ZoneClock.of(moment.timeZone)
        let nowMs = moment.atMs
        let window = Self.window(nowMs: nowMs, clock: clock, dayOffset: dayOffset)
        let grid = SlotGrid(firstMs: window.fromMs, stepMs: quarterMs, count: count, fromMs: window.fromMs, toMs: window.toMs)
        let nowIndex = dayOffset == 0 ? (grid.index(atMs: nowMs) ?? 0) : 0
        let currency = given ?? entry?.currency ?? "SEK"

        let prices = (shown ?? entry?.prices ?? []).filter { $0.totalMinor.isFinite && $0.durationMs > 0 }.sorted { $0.startMs < $1.startMs }
        let slots = (entry?.battery ?? []).sorted { $0.startMs < $1.startMs }
        let kinds = entry.map(PriceChart.PlanKinds.init)
        let charges = entry?.charges ?? []

        var minor = [Double?](repeating: nil, count: count)
        var planned = [PriceChart.Planned?](repeating: nil, count: count)
        var battery = [PlanStrip.Battery?](repeating: nil, count: count)
        var doing = [String](repeating: "", count: count)
        for i in 0..<count {
            let start = grid.startMs(i), end = grid.endMs(i)
            minor[i] = covering(prices, from: start, to: end)?.totalMinor
            // The plan holds from now on: the part of the quarter running
            // now still to come, and every quarter after it.
            guard end > nowMs else { continue }
            let from = max(start, nowMs)
            planned[i] = kinds?.kind(from: from, to: end)
            let slot = PriceChart.covering(slots, from: from, to: end)
            battery[i] = slot.flatMap { $0.batteryW > PlanGlance.idleW ? .stores : ($0.batteryW < -PlanGlance.idleW ? ($0.sells ? .sells : .gives) : nil) }
            var parts = [String]()
            if let b = battery[i], let w = slot?.batteryW {
                let word: String
                switch b {
                case .stores: word = PlanWord.passCharges.text
                case .gives: word = PlanWord.passDischarges.text
                case .sells: word = capitalised(PlanWord.givesSells.text)
                }
                parts.append(word + " " + Words.decimal(PowerFormat.text(w)))
            }
            if charges.contains(where: { $0.fromMs < end && $0.toMs > from }) {
                parts.append(parts.isEmpty ? PlanWord.car.text : PlanWord.carChargesWord.text)
            }
            doing[i] = parts.joined(separator: " · ")
        }

        let known = minor.compactMap { $0 }
        let lo = known.min() ?? 0, hi = known.max() ?? 0
        let thirds = minor.map { $0.map { PlanStrip.third($0, lo: lo, hi: hi) } }

        var landmarks: Set<Int> = [0, count - 1, nowIndex]
        if hi > lo {
            if let a = minor.firstIndex(where: { $0 == hi }) { landmarks.insert(a) }
            if let b = minor.firstIndex(where: { $0 == lo }) { landmarks.insert(b) }
        }

        // Whole local hours every six by the wall clock, so a day that
        // changes its clock still reads 00, 06, 12, 18; the window's end is
        // "24" when it falls on midnight.
        var ticks = [PlanStrip.Tick]()
        var t = clock.alignDown(window.fromMs, stepMs: 3_600_000)
        if t < window.fromMs { t += 3_600_000 }
        while t <= window.toMs + 1 {
            let minute = clock.minuteOfDay(t)
            if minute % 360 == 0 {
                let label = minute == 0 && t >= window.toMs - 1 && t > window.fromMs ? "24" : String(clock.label(t).prefix(2))
                ticks.append(PlanStrip.Tick(ms: t, label: label))
            }
            t += 3_600_000
        }

        // The cheapest two hours still ahead: eight quarters in a row, all
        // priced, with the lowest mean.
        var cheapest: Cheapest?
        if count - nowIndex >= 8 {
            for k in nowIndex...(count - 8) {
                let w = minor[k..<(k + 8)]
                guard !w.contains(where: { $0 == nil }) else { continue }
                let mean = w.reduce(0) { $0 + ($1 ?? 0) } / 8
                if cheapest == nil || mean < cheapest!.mean { cheapest = Cheapest(first: k, mean: mean) }
            }
        }

        // The passes are looked up over this day and the next, so that
        // the card under the price still finds the night's run in the
        // evening. They meet the prices still to come, as the band draws
        // them; a pass that starts after this day lies past its grid.
        let reach = SlotGrid(firstMs: window.fromMs, stepMs: quarterMs, count: 2 * count, fromMs: window.fromMs, toMs: window.fromMs + Double(2 * count) * quarterMs)
        let ahead: [Double?] = (0..<(2 * count)).map { i in
            let start = reach.startMs(i)
            guard dayOffset != 0 || start + quarterMs > nowMs else { return nil }
            return covering(prices, from: start, to: start + quarterMs)?.totalMinor
        }

        let kicker: String?
        switch (moment.state, moment.readAtMs) {
        case let (.plan, at?): kicker = PlanWord.plannedAt.format(clock.label(at))
        case let (.old, at?): kicker = PlanWord.oldPlan.format(clock.label(at))
        default: kicker = nil
        }

        return NowPrice(
            grid: grid,
            nowMs: nowMs,
            nowIndex: nowIndex,
            minor: minor,
            thirds: thirds,
            planned: planned,
            battery: battery,
            batteryRuns: PlanStrip.runs(battery),
            pending: PlanStrip.runs(minor.indices.map { minor[$0] == nil && grid.endMs($0) > nowMs ? true : nil }),
            scale: PriceScale(known, currency: currency),
            range: DayRange(known: known),
            cheapest: cheapest,
            passes: PlanPass.passes(entry, grid: reach, nowMs: nowMs, minor: ahead, clock: clock),
            ticks: ticks,
            landmarks: landmarks,
            quarters: (0..<count).map { i in
                Quarter(range: clock.label(grid.startMs(i)) + "–" + clock.label(grid.endMs(i)),
                        price: minor[i].map { Words.decimal(PriceStrip.whole($0, currency)) },
                        doing: doing[i])
            },
            kicker: kicker,
            grey: moment.isGrey,
            currency: currency,
            live: dayOffset == 0
        )
    }

    /// The price slot that covers most of `a..<b`: the one holding its
    /// start, else the next one starting inside it.
    static func covering(_ prices: [PriceSlot], from a: Double, to b: Double) -> PriceSlot? {
        guard let i = SlotLookup.clamped(prices, at: a, start: { $0.startMs }) else { return nil }
        let p = prices[i]
        if p.startMs <= a, a < p.startMs + p.durationMs { return p }
        let next = p.startMs > a ? i : i + 1
        return next < prices.count && prices[next].startMs < b ? prices[next] : nil
    }

    private static func capitalised(_ s: String) -> String { s.prefix(1).uppercased() + s.dropFirst() }
}
