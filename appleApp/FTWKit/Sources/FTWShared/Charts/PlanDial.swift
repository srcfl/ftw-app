import Foundation

/// The plan dial, as the phone, its widget and the watch all draw it: a
/// clock. One turn is twelve hours, 12 at the top and 6 at the bottom, so
/// 18:00 sits straight down as on any clock (Erik and Fredrik, 1 Nov 2026:
/// the 24-hour face made people read the figures at the edge and think).
/// The face opens on the twelve hours from now. A finger or the Crown that
/// runs on past their end turns the face to the next twelve, drawn whole
/// at once as far as the plan reaches, and back across the seam to these
/// (Fredrik, 4 Nov 2026: a face that stopped at noon and a sideways swipe
/// both felt wrong, and a face wound on a quarter at a time left the rest
/// of the turn behind).
///
/// The face is HannesB's planning clock (G, Fredrik, 29 Nov 2026), from
/// the outside in: the scale and the hours, the price as a thin ring in
/// three inks by its turn's thirds, the battery's runs as one band whose
/// colour grows stronger with the planned power, the car's dotted arc, and
/// the sun as a thin arc that brightens with the box's own forecast, never
/// astronomy, with an orb where it is strongest.
///
/// Each quarter still carries its price, in eight steps from zero
/// (`PriceScale`), for the watch's strip and a finger's readout.
///
/// Built on the chart engine (`SlotGrid`, `ZoneClock`) and worked out once
/// per plan and minute, so a finger or the Crown only reads a table.
public struct PlanDial: Equatable, Sendable {
    public static let quarterMs: Double = 15 * 60_000
    /// One turn: 12 hours of quarters, as on a clock.
    public static let count = 48
    /// A tick at full length stands for at least this much power, so a
    /// trickle never looks like the battery's most.
    static let leastFullW: Double = 1_000
    /// The block-glyph scale: ▁▂▃▄▅▆▇█.
    public static let levels = 8
    /// The box's forecast counts as sun from this many watts up.
    static let sunW: Double = 10
    /// An hour this close to now or to the turn's ends is left off: closer,
    /// its figure would sit on the hand or the seam. A quarter of an hour
    /// is 7.5° of the turn, which clears two mono digits on the phone and
    /// the watch.
    static let hourClearMs: Double = 15 * 60_000

    public enum Battery: Equatable, Sendable {
        case stores, gives, waits
    }

    public struct Quarter: Equatable, Sendable {
        public let startMs: Double
        /// Minor units per kWh, the consumer total. Nil before the market
        /// has priced it: the dial draws a stub, never a level.
        public let minor: Double?
        /// 0 to 7, from zero to the round top over the plan's prices.
        public let level: Int?
        public let battery: Battery
        /// The battery's planned power, site sign. Nil without a plan.
        public let batteryW: Double?
        public let car: Bool
        /// The goal, on the last quarter of the car's last window: the one
        /// that ends at it. Said once, not at every window on the way.
        public let carGoalPct: Double?
        /// Where the plan leaves the battery by the quarter's end, in
        /// percent. Nil when the box did not say.
        public let levelPct: Double?
        /// The sun the box's forecast expects in the quarter, in watts. Nil
        /// where it expects none.
        public var sunW: Double? = nil
        /// What of the battery's discharge the plan expects the home to
        /// sell, in watts (`PlanEntry.Slot.soldW`). Zero otherwise.
        public var soldW: Double = 0
        /// The car's mean charging power in the quarter, from its windows'
        /// energy. Nil where it does not charge, or the box gave no energy.
        public var carW: Double? = nil
        /// The heat the box writes, as the mean electric watts its zones
        /// are planned to draw. Nil where no zone it writes has a plan.
        public var heatW: Double? = nil
    }

    /// The rings outside the clock a viewer can switch on (HannesB's
    /// design, Fredrik 5 Dec 2026): the car's charging and the heat the
    /// box writes. Never shadow heat, which the box only watches.
    public enum Ring: String, CaseIterable, Sendable {
        case car, heat

        /// The rings in the order they stand outward from the clock.
        public static func shown(car: Bool, heat: Bool) -> [Ring] {
            allCases.filter { $0 == .car ? car : heat }
        }
    }

    /// A whole hour on the face: where it sits and its label, "18".
    public struct Hour: Equatable, Sendable {
        public let angle: Double
        public let label: String
    }

    /// A mark on the scale outside the rim, at a quarter's edge: longer on
    /// the hour.
    public struct Mark: Equatable, Sendable {
        public let angle: Double
        public let hour: Bool
        /// Every third hour (00, 03, 06 ...): the Charging clock marks these
        /// longer and lighter (`ticksQuarter` in design/laddning.dc.html).
        public let third: Bool
    }

    /// What colours a line in the middle: the kind it names.
    public enum Tint: Equatable, Sendable {
        case stores, gives, sells, car, solar, ink, faint
        /// A goal the plan will not reach, in the drawing's amber.
        case warn
    }

    /// A line in the middle: a faint label and what it says, "NEXT ·
    /// CHARGES 22:00".
    public struct Row: Equatable, Sendable {
        public let label: String
        public let text: String
        public let tint: Tint
    }

    public let grid: SlotGrid
    /// From the quarter holding now: twelve hours, or to `untilMs`.
    public let quarters: [Quarter]
    /// The first quarter on the face: 0 for the twelve hours from now, 48
    /// for the twelve after, once a finger or the Crown has turned it on
    /// (`wound(to:)`).
    public private(set) var offset = 0
    /// The power a full-length tick stands for: the most the battery moves
    /// in all the quarters, so a tick keeps its length from one turn to the
    /// next, and at least `leastFullW`.
    public let fullW: Double
    /// The sun at the area's full depth: the most the forecast expects in
    /// all it covers, so a dull morning stands lower than a bright noon,
    /// and at least `leastFullW`.
    public let sunFullW: Double
    /// Each whole hour on the face, by the household's clock, except the
    /// ones too close to the hand or the seam to read.
    public private(set) var hours: [Hour]
    /// The hours that carry a figure: the ones at the top, the right, the
    /// foot and the left, as 12, 15, 18 and 21, clear of the words at the
    /// seam.
    public private(set) var figures: [Hour]
    /// The scale: a mark at each quarter's edge on the face, none in the
    /// seam's gap.
    public private(set) var scale: [Mark]
    /// "NOW" just past the seam, or on a face wound on, "+12 H".
    public private(set) var startWord: String
    /// "+12 H" just behind the seam, where the twelve hours end.
    public private(set) var endWord: String
    /// Where the two words sit.
    public private(set) var startWordAngle: Double
    public private(set) var endWordAngle: Double
    public let nowMs: Double
    public let currency: String
    public let zone: TimeZone
    /// The cheapest two hours ahead, as quarter indices, when they stand
    /// out from the rest.
    public let cheapest: ClosedRange<Int>?
    /// "CHEAPEST 00:00–02:00 · 28,5 ÖRE", when `cheapest` is set.
    public let cheapestText: String?
    /// Where a finger or the Crown gives a light tap: now, the cheapest
    /// window's edges and each car goal.
    public let landmarks: Set<Int>
    /// The box sent a battery plan.
    public let hasPlan: Bool
    /// Where the box's forecast expects the sun from now on, sunrise to
    /// sunset. Empty without a forecast: no sky is drawn rather than one
    /// worked out from the calendar.
    public let sun: [ClosedRange<Double>]
    /// The whole of each day's daylight the forecast gives, gone by or not:
    /// the drawing shows the sun that has been faintly (`spast`).
    public let sunDays: [ClosedRange<Double>]
    /// Per quarter, read by a finger: "14:30", "98 ÖRE", "CHARGES ·
    /// 3,0 KW · CAR". Made once, so a drag costs a subscript.
    public let times: [String]
    /// The first quarter on the next day by the household's clock, where
    /// the middle names the day over the time; the quarters' count when
    /// there is none.
    public let tomorrowFrom: Int
    public let prices: [String]
    /// Per quarter, which third of its turn's prices it falls in: the
    /// price ring's ink. Nil before the market has priced it.
    public let thirds: [PriceChart.Third?]
    /// The middle with no finger down: what the battery does now, and
    /// what it does next and from when.
    public let rest: [Row]
    /// The middle under a finger, per quarter: what the plan does with the
    /// battery, and the car's charging or the sun the forecast expects.
    /// Made once, so a drag costs a subscript.
    public let under: [[Row]]
    /// The sun's line per quarter, for a middle whose car has a ring.
    let sunUnder: [Row]
    /// The car's and the heat's lines per quarter, and with no finger down.
    let carUnder: [Row]
    let heatUnder: [Row]
    let carRest: Row
    let heatRest: Row
    /// The box writes at least one heat zone: the heat ring is there to
    /// switch on, planned or not.
    public let hasHeat: Bool
    /// The car's power at its ring's full strength: the most in all the
    /// quarters, and at least `leastFullW`.
    public let carFullW: Double
    /// The heat's power at full strength, per turn of twelve hours: the
    /// most the turn runs, and at least `leastFullW`.
    let heatTurnFullW: [Double]

    /// The dial at `nowMs`. Prices come from the price record where it has
    /// them, else from the plan's own. `untilMs` runs the quarters on past
    /// twelve hours to that time, so a finger can turn the face on into the
    /// rest of the plan; the face itself is always twelve hours.
    public init(plan: PlanEntry?, prices: PriceEntry?, nowMs: Double, untilMs: Double? = nil) {
        let zoneID = plan?.timeZone ?? prices?.timeZone
        let zone = zoneID.flatMap(TimeZone.init(identifier:)) ?? .current
        let clock = ZoneClock.of(zone)
        let first = clock.alignDown(nowMs, stepMs: Self.quarterMs)
        let count = untilMs.map { max(Self.count, Int((($0 - first) / Self.quarterMs).rounded(.up))) } ?? Self.count
        let grid = SlotGrid(firstMs: first, stepMs: Self.quarterMs, count: count, fromMs: first, toMs: first + Double(count) * Self.quarterMs)

        let slots = (prices?.prices.slots.isEmpty == false ? prices!.prices.slots : plan?.prices ?? [])
            .filter { $0.totalMinor.isFinite }
            .sorted { $0.startMs < $1.startMs }
        let battery = (plan?.battery ?? []).sorted { $0.startMs < $1.startMs }
        let charges = plan?.charges ?? []
        let currency = prices?.prices.currency ?? plan?.currency ?? "SEK"

        // What holds in the part of quarter `q` still to come: the box
        // starts its plan the moment it makes it, so the first slot often
        // begins inside the quarter running now.
        func holding<T>(_ items: [T], _ q: Int, start: KeyPath<T, Double>, length: KeyPath<T, Double>) -> T? {
            let a = max(grid.startMs(q), nowMs), b = grid.endMs(q)
            let i = Self.last(items, atOrBefore: a, start: start)
            if let i, a < items[i][keyPath: start] + items[i][keyPath: length] { return items[i] }
            let next = (i ?? -1) + 1
            return next < items.count && items[next][keyPath: start] < b ? items[next] : nil
        }
        func price(_ q: Int) -> Double? { holding(slots, q, start: \.startMs, length: \.durationMs)?.totalMinor }
        let power = (plan?.daylight?.power ?? []).sorted { $0.fromMs < $1.fromMs }
        // The forecast's watts at the middle of the part of quarter `q` to
        // come.
        func sunW(_ q: Int) -> Double? {
            let mid = (max(grid.startMs(q), nowMs) + grid.endMs(q)) / 2
            guard let k = Self.last(power, atOrBefore: mid, start: \.fromMs), mid < power[k].toMs else { return nil }
            return power[k].w
        }
        func planned(_ q: Int) -> PlanEntry.Slot? { holding(battery, q, start: \.startMs, length: \.durationMs) }
        // Heat the box writes, never shadow heat: the device runs that
        // itself.
        let written = (plan?.heat ?? []).filter(\.write)
        let heatPlans = written.filter(\.planned)
        func heatW(_ q: Int) -> Double? {
            let a = max(grid.startMs(q), nowMs), b = grid.endMs(q)
            let ws = heatPlans.compactMap { $0.meanW(fromMs: a, toMs: b) }
            return ws.isEmpty ? nil : ws.reduce(0, +)
        }
        // The car's power from its windows: their energy over their length.
        func carW(_ q: Int) -> Double? {
            let a = max(grid.startMs(q), nowMs), b = grid.endMs(q)
            let ws = charges.filter { $0.fromMs < b && $0.toMs > a && $0.toMs > $0.fromMs }.compactMap { c in
                c.energyWh.map { $0 / (c.toMs - c.fromMs) * 3_600_000 }
            }
            return ws.isEmpty ? nil : ws.reduce(0, +)
        }

        let minors = (0..<count).map { price($0) }
        let scale = PriceScale(minors.compactMap { $0 }, currency: currency)

        var goals = [Int: Double]()
        for c in charges where c.toMs > first && c.fromMs < grid.toMs && plan?.chargesAgain(after: c) != true {
            if let pct = c.targetPct, let i = grid.index(atMs: c.toMs - 1) { goals[i] = pct }
        }

        let quarters = (0..<count).map { i in
            let start = grid.startMs(i), end = grid.endMs(i)
            let slot = planned(i)
            let w = slot?.batteryW
            let action: Battery = w.map { $0 > PlanGlance.idleW ? .stores : ($0 < -PlanGlance.idleW ? .gives : .waits) } ?? .waits
            var q = Quarter(
                startMs: start,
                minor: minors[i],
                level: minors[i].map { scale.step($0) - 1 },
                battery: action,
                batteryW: w,
                car: charges.contains { $0.fromMs < end && $0.toMs > start },
                carGoalPct: goals[i],
                levelPct: slot?.levelPct
            )
            q.sunW = sunW(i)
            q.soldW = slot?.soldW ?? 0
            q.carW = q.car ? carW(i) : nil
            q.heatW = heatW(i)
            return q
        }

        let unit = PriceUnits.unit(currency)
        func figure(_ minor: Double) -> String { Words.decimal(PriceStrip.text(abs(minor), currency)) }

        // The cheapest two hours of all the quarters ahead: with the whole
        // plan, the ones Now's and the lanes' sentence name.
        var cheapest: ClosedRange<Int>?
        var cheapestText: String?
        let ahead = slots.filter { $0.startMs + $0.durationMs > nowMs && $0.startMs < grid.toMs }
        if ahead.count >= 2, let block = PriceStrip.bestBlock(ahead, hours: 2, cheapest: true) {
            let mean = ahead.map(\.totalMinor).reduce(0, +) / Double(ahead.count)
            if block.meanMinor < mean * PlanGlance.cheapShare || block.meanMinor < 0,
               let a = grid.index(atMs: max(block.startMs, nowMs)), let b = grid.index(atMs: min(block.endMs, grid.toMs) - 1), a <= b {
                cheapest = a...b
                cheapestText = PriceWord.cheapest.format(clock.label(block.startMs) + "–" + clock.label(block.endMs), figure(block.meanMinor) + " " + unit.label.uppercased())
            }
        }

        var marks: Set<Int> = [0]
        if let cheapest { marks.formUnion([cheapest.lowerBound, cheapest.upperBound]) }
        marks.formUnion(goals.keys)

        let unitWord = unit.label.uppercased()
        self.grid = grid
        self.quarters = quarters
        fullW = max(Self.leastFullW, quarters.compactMap { $0.batteryW.map(abs) }.max() ?? 0)
        carFullW = max(Self.leastFullW, quarters.compactMap(\.carW).max() ?? 0)
        heatTurnFullW = stride(from: 0, to: count, by: Self.count).map { t in
            max(Self.leastFullW, quarters[t..<min(count, t + Self.count)].compactMap(\.heatW).max() ?? 0)
        }
        hasHeat = !written.isEmpty
        sunFullW = max(Self.leastFullW, power.map(\.w).max() ?? 0)
        hours = []
        self.nowMs = nowMs
        self.currency = currency
        self.zone = zone
        self.cheapest = cheapest
        self.cheapestText = cheapestText
        landmarks = marks
        hasPlan = !battery.isEmpty
        // The forecast from now on: a guess at the sun gone by says nothing.
        sunDays = (plan?.daylight?.sun ?? []).compactMap { $0.fromMs < $0.toMs ? $0.fromMs...$0.toMs : nil }
        sun = (plan?.daylight?.sun ?? []).compactMap { s in
            let from = max(s.fromMs, nowMs), to = min(s.toMs, grid.toMs)
            return from < to ? from...to : nil
        }
        // A time from the next midnight on is tomorrow's, named apart from
        // the time so neither is cut to fit.
        let midnight = nowMs + Double(1440 - clock.minuteOfDay(nowMs)) * 60_000
        times = (0..<count).map { i in clock.label(i == 0 ? nowMs : grid.startMs(i)) }
        tomorrowFrom = (0..<count).first { grid.startMs($0) >= midnight } ?? count
        self.prices = minors.map { m in m.map { figure($0) + " " + unitWord } ?? DialWord.noPrice.text }
        // Each turn's prices by thirds of its own range, as the strip under
        // the dial reads the same twelve hours.
        thirds = (0..<count).map { i in
            guard let m = minors[i] else { return nil }
            let turn = minors[(i / Self.count * Self.count)..<min(count, (i / Self.count + 1) * Self.count)].compactMap { $0 }
            return PlanStrip.third(m, lo: turn.min() ?? m, hi: turn.max() ?? m)
        }
        let kw = { (w: Double) in Words.decimal(PowerFormat.text(w)).uppercased() }
        let hasPlan = !battery.isEmpty
        let nextFrom = (1..<count).first { quarters[$0].batteryW != nil && quarters[$0].battery != quarters[0].battery }
        let next = hasPlan ? nextFrom.map { j in
            let (word, tint) = Self.act(quarters[j])
            return Row(label: DialWord.next.text, text: word + " " + clock.label(grid.startMs(j)), tint: tint)
        } : nil
        let (nowWord, nowTint) = hasPlan ? Self.act(quarters[0]) : (DialWord.noPlan.text, Tint.faint)
        rest = [
            Row(label: DialWord.now.text, text: nowWord, tint: nowTint),
            next ?? Row(label: DialWord.next.text, text: "–", tint: .faint),
        ]
        under = quarters.map { q in
            var plan: String
            switch (q.battery, q.batteryW) {
            case (_, nil): plan = DialWord.noPlan.text
            case (.stores, let w?): plan = DialWord.stores.format(kw(w))
            case (.gives, _) where q.soldW > 0: plan = DialWord.givesSells.format(kw(q.soldW))
            case (.gives, let w?): plan = DialWord.gives.format(kw(w))
            case (.waits, _): plan = DialWord.waits.text
            }
            if let level = q.levelPct { plan += " · " + PlanGlance.percent(level) }
            let second: Row
            if q.car {
                second = Row(label: DialWord.car.text, text: q.carGoalPct.map { DialWord.to.format(PlanGlance.percent($0)) } ?? DialWord.charges.text, tint: .car)
            } else if let w = q.sunW, w >= Self.sunW {
                second = Row(label: DialWord.sun.text, text: "~" + kw(w), tint: .solar)
            } else {
                second = Row(label: DialWord.sun.text, text: "–", tint: .faint)
            }
            return [Row(label: DialWord.plan.text, text: plan, tint: q.batteryW == nil ? .faint : Self.act(q).1), second]
        }
        sunUnder = quarters.map { q in
            guard let w = q.sunW, w >= Self.sunW else { return Row(label: DialWord.sun.text, text: "–", tint: .faint) }
            return Row(label: DialWord.sun.text, text: "~" + kw(w), tint: .solar)
        }
        // A ring's line: its power while it runs, else nothing.
        func carLine(_ q: Quarter) -> Row? {
            guard q.car else { return nil }
            return Row(label: DialWord.car.text, text: q.carW.map(kw) ?? DialWord.charges.text, tint: .car)
        }
        func heatLine(_ q: Quarter) -> Row? {
            guard let w = q.heatW, w > 0 else { return nil }
            return Row(label: DialWord.heat.text, text: kw(w), tint: .ink)
        }
        // With no plan for any zone the box writes, the heat line says so:
        // "nothing planned" and "no plan" are different sentences.
        let heatIdle = Row(label: DialWord.heat.text, text: heatPlans.isEmpty ? DialWord.noPlan.text : "–", tint: .faint)
        carUnder = quarters.map { carLine($0) ?? Row(label: DialWord.car.text, text: "–", tint: .faint) }
        heatUnder = quarters.map { heatLine($0) ?? heatIdle }
        // With no finger down: the power now, or from when it starts.
        func ringRest(_ label: DialWord, _ line: (Quarter) -> Row?, idle: Row, tint: Tint) -> Row {
            if let now = line(quarters[0]) { return now }
            guard let j = (1..<count).first(where: { line(quarters[$0]) != nil }) else { return idle }
            return Row(label: label.text, text: DialWord.from.format(clock.label(grid.startMs(j))), tint: tint)
        }
        carRest = ringRest(.car, carLine, idle: Row(label: DialWord.car.text, text: "–", tint: .faint), tint: .car)
        heatRest = ringRest(.heat, heatLine, idle: heatIdle, tint: .ink)
        figures = []
        self.scale = []
        startWord = ""
        endWord = ""
        startWordAngle = 0
        endWordAngle = 0
        placeFace()
    }

    /// The lines in the middle with `rings` shown: the battery's two, then
    /// one per ring. Under a finger the second line is the sun's once the
    /// car has its own.
    public func lines(_ i: Int?, rings: [Ring]) -> [Row] {
        guard let i else { return rest + rings.map { $0 == .car ? carRest : heatRest } }
        let base = rings.contains(.car) ? [under[i][0], sunUnder[i]] : under[i]
        return base + rings.map { $0 == .car ? carUnder[i] : heatUnder[i] }
    }

    /// The rings' line under the clock, as `plan.dc.html` has it: with no
    /// finger down each ring's power now or from when it starts ("CAR FROM
    /// 22:30", "HEAT FROM 18:30"), under a finger its power then.
    public func ringLines(_ i: Int?, rings: [Ring]) -> [Row] {
        rings.map { r in
            guard let i else { return r == .car ? carRest : heatRest }
            return r == .car ? carUnder[i] : heatUnder[i]
        }
    }

    /// What the battery does in a quarter, in a word, and its colour.
    static func act(_ q: Quarter) -> (String, Tint) {
        switch (q.battery, q.batteryW) {
        case (_, nil): return (DialWord.noPlan.text, .faint)
        case (.stores, _): return (DialWord.charges.text, .stores)
        case (.gives, _) where q.soldW > 0: return (DialWord.dischargesSells.text, .sells)
        case (.gives, _): return (DialWord.discharges.text, .gives)
        case (.waits, _): return (DialWord.waits.text, .ink)
        }
    }

    // MARK: Turning on

    /// The face turned on to begin at quarter `o`, held to the turns the
    /// plan reaches.
    public func wound(to o: Int) -> PlanDial {
        let o = min(max(0, o), maxOffset)
        guard o != offset else { return self }
        var d = self
        d.offset = o
        d.placeFace()
        return d
    }

    /// Where the face begins with quarter `i` under a finger or the Crown:
    /// the start of the turn of twelve hours that holds it, so the face
    /// shows the whole of that turn at once.
    public func offset(keeping i: Int) -> Int { min(max(0, i / Self.count * Self.count), maxOffset) }

    /// The furthest the face turns on: to the turn that holds the plan's
    /// last quarter.
    public var maxOffset: Int { max(0, (quarters.count - 1) / Self.count * Self.count) }

    /// The quarters on the face: a whole turn, or what the plan has of the
    /// last.
    public var window: Range<Int> { offset..<min(quarters.count, offset + Self.count) }

    /// How far either side of the seam the scale, the rim and the price
    /// ring stop, so the hand's knob sits in a gap: about ten minutes.
    public static let rimGapMs: Double = 576_000
    /// The same gap as an angle.
    public static var rimGap: Double { rimGapMs / 43_200_000 * 2 * .pi }
    /// Where "NOW" and "+12 H" sit from the seam: just past it, and an hour
    /// short of it, clear of the knob.
    static let startWordMs: Double = 12 * 60_000
    static let endWordMs: Double = 54 * 60_000
    /// How near a figure may come to either word.
    static let startWordClearMs: Double = 14 * 60_000
    static let endWordClearMs: Double = 20 * 60_000
    /// How near a figure may come to the seam from behind, where it would
    /// read as the hour of now.
    static let figureEndClearMs: Double = 30 * 60_000

    /// The hours, the figures, the scale and the words at the seam of the
    /// face now shown.
    private mutating func placeFace() {
        let clock = ZoneClock.of(zone)
        let hourMs = 3_600_000.0
        let start = offset == 0 ? nowMs : grid.startMs(offset), end = grid.startMs(offset) + Double(Self.count) * Self.quarterMs
        var hours = [Hour](), figures = [Hour]()
        var t = clock.alignDown(start, stepMs: hourMs) + hourMs
        while t < end {
            if t - start >= Self.hourClearMs, end - t >= Self.hourClearMs, clock.minuteOfDay(t) % 60 == 0 {
                let hour = Hour(angle: Self.clockAngle(t, clock: clock), label: String(clock.label(t).prefix(2)))
                hours.append(hour)
                if clock.minuteOfDay(t) % 180 == 0, end - t >= Self.figureEndClearMs,
                   abs(t - (start + Self.startWordMs)) >= Self.startWordClearMs,
                   abs(t - (end - Self.endWordMs)) >= Self.endWordClearMs {
                    figures.append(hour)
                }
            }
            t += hourMs
        }
        var scale = [Mark]()
        t = clock.alignDown(start, stepMs: Self.quarterMs) + Self.quarterMs
        while t < end {
            if t - start >= Self.rimGapMs, end - t >= Self.rimGapMs {
                scale.append(Mark(angle: Self.clockAngle(t, clock: clock), hour: clock.minuteOfDay(t) % 60 == 0, third: clock.minuteOfDay(t) % 180 == 0))
            }
            t += Self.quarterMs
        }
        self.hours = hours
        self.figures = figures
        self.scale = scale
        startWord = offset == 0 ? DialWord.now.text : DialWord.hoursOn.format(String(offset / 4))
        endWord = DialWord.hoursOn.format(String((offset + Self.count) / 4))
        startWordAngle = Self.clockAngle(start + Self.startWordMs, clock: clock)
        endWordAngle = Self.clockAngle(end - Self.endWordMs, clock: clock)
    }

    /// The index of the last element starting at or before `t`, by one
    /// binary search over sorted starts.
    static func last<T>(_ items: [T], atOrBefore t: Double, start: KeyPath<T, Double>) -> Int? {
        var lo = 0, hi = items.count
        while lo < hi {
            let mid = (lo + hi) / 2
            if items[mid][keyPath: start] <= t { lo = mid + 1 } else { hi = mid }
        }
        return lo == 0 ? nil : lo - 1
    }

    /// The quarters whose battery or car a new plan changed, on the same
    /// turn. A dial that moved on by a quarter compares nothing.
    public func moved(from old: PlanDial) -> [Int] {
        guard old.grid == grid, old.quarters.count == quarters.count else { return [] }
        return quarters.indices.filter { old.quarters[$0].battery != quarters[$0].battery || old.quarters[$0].car != quarters[$0].car }
    }

    // MARK: Where things sit

    /// Radians clockwise from the top for a moment on the household clock,
    /// as on a clock's face: 12 and 00 at the top, 15 and 03 on the right,
    /// 18 and 06 at the bottom, 21 and 09 on the left.
    public func angle(_ ms: Double) -> Double { Self.clockAngle(ms, clock: ZoneClock.of(zone)) }

    static func clockAngle(_ ms: Double, clock: ZoneClock) -> Double {
        let half = 43_200_000.0
        var local = (ms + clock.offsetMs(ms)).truncatingRemainder(dividingBy: half)
        if local < 0 { local += half }
        return local / half * 2 * .pi
    }

    /// How long quarter `i`'s tick is, 0 to 1 of the ring: the battery's
    /// planned power against `fullW`. Nil while it waits or with no plan.
    public func reach(_ i: Int) -> Double? {
        let q = quarters[i]
        guard q.battery != .waits, let w = q.batteryW else { return nil }
        return min(1, abs(w) / fullW)
    }

    /// The share of quarter `i`'s tick the home sells, 0 to 1: its outer
    /// end, in the grid's colour, as far as the power that leaves the home.
    public func soldShare(_ i: Int) -> Double {
        let q = quarters[i]
        guard q.battery == .gives, let w = q.batteryW, w < 0 else { return 0 }
        return min(1, q.soldW / -w)
    }

    /// How deep the sun's area is in quarter `i`, 0 to 1: the forecast's
    /// watts against `sunFullW`. Nil where it expects no sun.
    public func sunReach(_ i: Int) -> Double? {
        quarters[i].sunW.map { min(1, $0 / sunFullW) }
    }

    /// Stretches of the face's quarters that share a value; nil breaks a
    /// stretch. Indices count from the plan's first quarter.
    public func runs<Value: Equatable & Sendable>(_ value: (Int) -> Value?) -> [PlanStrip.Run<Value>] {
        PlanStrip.runs(window.map(value)).map { PlanStrip.Run(first: $0.first + window.lowerBound, count: $0.count, value: $0.value) }
    }

    /// The battery's runs on the face: the band.
    public var batteryRuns: [PlanStrip.Run<Battery>] {
        runs { i in reach(i) == nil ? nil : quarters[i].battery }
    }

    /// The price's runs by third: the thin ring.
    public var priceRuns: [PlanStrip.Run<PriceChart.Third>] { runs { thirds[$0] } }

    /// The sun's runs: the inner arc.
    public var sunRuns: [PlanStrip.Run<Bool>] { runs { sunReach($0) == nil ? nil : true } }

    /// How strong a ring stands in quarter `i`, 0 to 1: the car's power
    /// against the most in all the quarters, the heat's against the most
    /// in its turn. Nil where it does not run: heat only where the plan
    /// gives it energy. A car window the box gave no energy for stands
    /// whole.
    public func reach(_ ring: Ring, _ i: Int) -> Double? {
        let q = quarters[i]
        switch ring {
        case .car:
            guard q.car else { return nil }
            return q.carW.map { min(1, $0 / carFullW) } ?? 1
        case .heat:
            guard let w = q.heatW, w > 0 else { return nil }
            return min(1, w / heatFullW(i))
        }
    }

    /// The heat's power at full strength in quarter `i`'s turn.
    public func heatFullW(_ i: Int) -> Double { heatTurnFullW[min(heatTurnFullW.count - 1, i / Self.count)] }

    /// A ring's runs on the face.
    public func runs(_ ring: Ring) -> [PlanStrip.Run<Bool>] { runs { reach(ring, $0) == nil ? nil : true } }

    /// Where quarters `first` to `last` begin and end on the face, as
    /// distances round the turn from the seam: from now in the quarter
    /// running now, and never a whole turn on.
    public func span(_ first: Int, _ last: Int) -> ClosedRange<Double> {
        let a = along(max(grid.startMs(first), offset == 0 ? nowMs : grid.startMs(offset)))
        var b = along(grid.endMs(last))
        if b <= a { b = 2 * .pi }
        return a...b
    }

    /// The quarter on the face where the forecast expects the most sun,
    /// the middle of it if it holds there a while: where the orb rests.
    /// Nil without sun on the face.
    public var sunPeak: Int? {
        let lit = window.filter { sunReach($0) != nil }
        guard let most = lit.compactMap({ quarters[$0].sunW }).max(), let first = lit.first(where: { quarters[$0].sunW == most }) else { return nil }
        var last = first
        while last + 1 < window.upperBound, quarters[last + 1].sunW == most { last += 1 }
        return (first + last) / 2
    }

    /// Where the orb sits with a finger on quarter `i`: on it while the
    /// forecast expects sun then, else where the sun is strongest.
    public func orb(selected i: Int?) -> Int? {
        if let i, window.contains(i), sunReach(i) != nil { return i }
        return sunPeak
    }

    /// Where the middle of quarter `i` sits.
    public func angle(quarter i: Int) -> Double { angle(grid.startMs(i) + Self.quarterMs / 2) }

    /// Where the face begins and ends: at now, and on a turn after at the
    /// same place on the ring.
    public var seam: Double { angle(grid.startMs(offset)) }

    /// How much of the turn, up to the seam, fades: three hours.
    public static let turnFadeShare = 0.25
    /// The strength left of a mark at the very end of the turn.
    public static let turnFadeFloor = 0.25

    /// Where the rim says "tomorrow": the half hour nearest the middle of the
    /// first run of sun on the face that the next day holds, so the word sits
    /// between two hours and clear of the hand. Nil with no such sun, as on a
    /// face wound past tomorrow, and for the sun of a morning already begun.
    public var sunTomorrowAngle: Double? {
        let lastTomorrow = tomorrowFrom + 96
        guard let first = window.first(where: { $0 >= tomorrowFrom && $0 < lastTomorrow && sunReach($0) != nil }) else { return nil }
        var last = first
        while last + 1 < window.upperBound, sunReach(last + 1) != nil { last += 1 }
        let middle = (grid.startMs(first) + grid.endMs(last)) / 2
        let clock = ZoneClock.of(zone)
        let halfHour = 1_800_000.0
        // Half past, never on the hour, where a figure stands.
        var at = clock.alignDown(middle, stepMs: 2 * halfHour) + halfHour
        // Clear of the words at the seam: "+12 H" an hour short of its end,
        // and "NOW" just past its start.
        let start = offset == 0 ? nowMs : grid.startMs(offset), end = grid.startMs(offset) + Double(Self.count) * Self.quarterMs
        while end - at < 3 * halfHour { at -= 2 * halfHour }
        guard at - start >= Self.startWordMs + 2 * Self.startWordClearMs else { return nil }
        return angle(at)
    }

    public var tomorrowWord: String { PriceWord.tomorrow.text }

    /// The sun's spans on the face as distances round the turn from the
    /// seam, 0 to 2π. A span under way at the seam starts at 0, never a
    /// whole turn on, and one that runs to the end of the face ends at 2π.
    /// Like the ticks, the ends follow the household's clock.
    public var sunAlong: [ClosedRange<Double>] {
        let from = offset == 0 ? nowMs : grid.startMs(offset), to = grid.startMs(offset) + Double(Self.count) * Self.quarterMs
        return sun.compactMap { span in
            let lo = max(span.lowerBound, from), hi = min(span.upperBound, to)
            guard lo < hi else { return nil }
            let a = along(lo)
            var b = along(hi)
            if b <= a { b += 2 * .pi }
            return a...b
        }
    }

    /// A stretch of today's daylight already gone by: where it sits round
    /// the turn, and how far through its day it runs (0 to 1 from sunrise to
    /// sunset), for the sun's faint tail (`spast`: from sunrise to 10 minutes
    /// before now). Only on the first face; none without a forecast.
    public struct SunGone: Equatable, Sendable {
        public let along: ClosedRange<Double>
        public let day: ClosedRange<Double>
    }

    public var sunGone: [SunGone] {
        guard offset == 0 else { return [] }
        let clock = ZoneClock.of(zone)
        let midnight = nowMs - Double(clock.minuteOfDay(nowMs)) * 60_000
        let end = nowMs - 0.16 * 3_600_000
        return sunDays.compactMap { d in
            guard d.lowerBound >= midnight, d.lowerBound < end else { return nil }
            let hi = min(d.upperBound, end)
            let a = along(d.lowerBound)
            var b = along(hi)
            if b <= a { b += 2 * .pi }
            return SunGone(along: a...b, day: 0...((hi - d.lowerBound) / (d.upperBound - d.lowerBound)))
        }
    }

    /// Where today's sun rose, as a distance round the turn from the seam,
    /// when that was after midnight: the drawing's tick at sunrise.
    public var sunRises: [Double] {
        guard offset == 0 else { return [] }
        let clock = ZoneClock.of(zone)
        let midnight = nowMs - Double(clock.minuteOfDay(nowMs)) * 60_000
        return sunDays.compactMap { $0.lowerBound >= midnight && $0.lowerBound < nowMs + Double(Self.count) * Self.quarterMs ? along($0.lowerBound) : nil }
    }

    /// How far round the turn from the seam `ms` sits, 0 up to 2π.
    public func along(_ ms: Double) -> Double {
        let a = (angle(ms) - seam).truncatingRemainder(dividingBy: 2 * .pi)
        return a < 0 ? a + 2 * .pi : a
    }

    /// Where the hand points: now, or the start of the quarter chosen.
    public func handAngle(selected: Int?) -> Double {
        guard let i = selected, i > 0 else { return angle(nowMs) }
        return angle(grid.startMs(i))
    }

    /// The quarter under a finger `x` right of and `y` below the dial's
    /// centre, counted from now. One turn holds each quarter of the face
    /// once, so the angle finds it; the quarter before tells which turn.
    /// A finger that runs on past the face's end reads on into the
    /// quarters after it, and the face turns to the twelve hours that hold
    /// them (`offset(keeping:)`). Back past now it stays on now.
    public func index(x: Double, y: Double, from previous: Int?) -> Int {
        var a = atan2(x, -y)
        if a < 0 { a += 2 * .pi }
        var along = a - seam
        if along < 0 { along += 2 * .pi }
        var i = offset + min(Self.count - 1, Int(along / (2 * .pi) * Double(Self.count)))
        if let previous {
            if i - previous > Self.count / 2 { i -= Self.count }
            if previous - i > Self.count / 2 { i += Self.count }
        }
        return min(max(0, i), quarters.count - 1)
    }

    // MARK: What a finger or the Crown reads

    /// "14:30"
    public func time(_ i: Int) -> String { times[i] }

    /// "TOMORROW" over a time on the next day, else nil.
    public func day(_ i: Int) -> String? { i >= tomorrowFrom ? PriceWord.tomorrow.text : nil }

    /// "TOMORROW 04:30", or "14:30": the day and the time in one, for
    /// VoiceOver.
    public func when(_ i: Int) -> String { day(i).map { $0 + " " + times[i] } ?? times[i] }

    /// "98", or "–" before the price is known: the widget's middle.
    public func figure(_ i: Int) -> String {
        quarters[i].minor.map { Words.decimal(PriceStrip.text($0, currency)) } ?? "–"
    }

    /// "98 öre", or "—" before the price is known.
    public func price(_ i: Int) -> String {
        guard let minor = quarters[i].minor else { return "—" }
        return "\(Words.decimal(PriceStrip.text(minor, currency))) \(PriceUnits.unit(currency).label)"
    }

    /// What the plan does in quarter `i`: "Battery stores 3.0 kW · car
    /// charges", "Battery waits · cheapest".
    public func what(_ i: Int) -> String {
        let q = quarters[i]
        var parts = [String]()
        switch (q.battery, q.batteryW) {
        case (_, nil): parts.append(WatchWord.noPlan.text)
        case (.stores, let w?): parts.append("\(WatchWord.batteryStores.text) \(Words.decimal(PowerFormat.text(w)))")
        case (.gives, let w?) where q.soldW > 0: parts.append("\(WatchWord.batteryGives.text) \(Words.decimal(PowerFormat.text(w))), \(WatchWord.selling.text) \(Words.decimal(PowerFormat.text(q.soldW)))")
        case (.gives, let w?): parts.append("\(WatchWord.batteryGives.text) \(Words.decimal(PowerFormat.text(w)))")
        case (.waits, _): parts.append(WatchWord.batteryWaits.text)
        }
        if let level = q.levelPct { parts.append(PlanGlance.percent(level)) }
        if let goal = q.carGoalPct {
            parts.append(WatchWord.carGoal.format(PlanGlance.percent(goal)))
        } else if q.car {
            parts.append(WatchWord.carCharges.text)
        }
        if let w = q.heatW, w > 0 { parts.append(WatchWord.heat.format(Words.decimal(PowerFormat.text(w)))) }
        if let cheapest, cheapest.contains(i) { parts.append(WatchWord.cheapestMark.text) }
        if q.minor == nil { parts.append(WatchWord.noPriceYet.text.lowercased()) }
        return parts.joined(separator: " · ")
    }
}

/// The dial's mono words, on the phone and the watch. The English is the
/// key; the Swedish lives in `Resources/sv.lproj/Dial.strings`, and a test
/// checks each one has it.
enum DialWord: String, CaseIterable {
    case stores = "CHARGES · %@"
    case gives = "DISCHARGES · %@"
    case givesSells = "DISCHARGES · SELLS %@"
    case charges = "CHARGES"
    case discharges = "DISCHARGES"
    case dischargesSells = "DISCHARGES · SELLS"
    case waits = "WAITS"
    case noPlan = "NO PLAN"
    case car = "CAR"
    case to = "TO %@"
    case now = "NOW"
    case next = "NEXT"
    case plan = "PLAN"
    case sun = "SUN"
    case heat = "HEAT"
    case from = "FROM %@"
    case hoursOn = "+%@ H"
    case noPrice = "NO PRICE YET"
    case planned = "PLANNED %@"
    case plannedOld = "PLAN FROM %@ · OLD"
    case saving = "ABOUT %@ LESS THAN NO BATTERY · TO %@"
    case title = "Plan dial"
    case summary = "The next twelve hours as a clock: what the battery does and when the car charges."

    var text: String { Words.bundle.localizedString(forKey: rawValue, value: rawValue, table: "Dial") }

    func format(_ args: String...) -> String {
        var out = text
        for a in args {
            guard let r = out.range(of: "%@") else { break }
            out.replaceSubrange(r, with: a)
        }
        return out
    }
}

extension PlanDial {
    /// "Plan dial", for the widget gallery and VoiceOver.
    public static var title: String { DialWord.title.text }
    public static var summary: String { DialWord.summary.text }

    /// "PLANNED 16:51", or once old, "PLAN FROM 14:05 · OLD".
    public static func planned(atMs: Double, old: Bool, zone: TimeZone) -> String {
        (old ? DialWord.plannedOld : DialWord.planned).format(ZoneClock.of(zone).label(atMs))
    }
}
