import Foundation
import FTWShared

/// A node's own History view in words (Fredrik, 30 Nov 2026): what it did
/// over the day, the week, the month or the year shown, as a figure, the
/// word for it and the other way for the battery and the grid; under a
/// finger the same for one day, or one month of a year. Every figure is
/// the box's, summed only where it recorded the node.
public struct NodeHistoryGlance: Equatable, Sendable {
    public struct Reading: Equatable, Sendable {
        /// "31,2".
        public var figure: String
        /// "kWh".
        public var unit: String
        /// "Charged".
        public var word: String
        /// The other way, or why there is no figure: "Discharged 28 kWh".
        public var other: String?
        /// The box said; false holds the shape until it does.
        public var known: Bool

        public init(figure: String, unit: String, word: String, other: String?, known: Bool) {
            self.figure = figure
            self.unit = unit
            self.word = word
            self.other = other
            self.known = known
        }
    }

    public var reading: Reading
    /// One per slot of a week, a month or a year; empty for a day.
    public var slots: [Reading]
    /// Over the bar under a finger: "TUE 25 NOV", "MARCH".
    public var tags: [String]
    /// What is missing: "3 days not recorded".
    public var note: String?

    public init(reading: Reading, slots: [Reading], tags: [String], note: String?) {
        self.reading = reading
        self.slots = slots
        self.tags = tags
        self.note = note
    }

    /// The figure and the words for energy into the site and out of it.
    public static func reading(_ node: EnergyNode, inWh: Double, outWh: Double) -> Reading {
        let parts = Self.parts(AppWords.energy(inWh))
        return Reading(figure: parts.figure, unit: parts.unit, word: word(node), other: other(node, outWh), known: true)
    }

    /// No figure: the box has no record, or what happens now.
    public static func none(_ node: EnergyNode, saying: String?) -> Reading {
        Reading(figure: "—", unit: "kWh", word: word(node), other: saying, known: true)
    }

    /// The shape a reading holds, redacted, until the box has said.
    public static func shape(_ node: EnergyNode) -> Reading {
        var r = reading(node, inWh: 0, outWh: 0)
        r.known = false
        return r
    }

    /// A week, a month or a year from the node's row: the sum of the
    /// slots the box recorded, and each slot on its own.
    public static func period(_ node: EnergyNode, row: PeriodRow, period: HistoryPeriod, nowMs: Double, calendar: Calendar) -> NodeHistoryGlance {
        let counted = row.bars.filter { [.measured, .gaps, .soFar].contains($0.kind) }
        let reading: Reading
        if !row.known {
            reading = shape(node)
        } else if counted.isEmpty {
            reading = none(node, saying: row.line)
        } else {
            reading = Self.reading(node, inWh: counted.map(\.inWh).reduce(0, +), outWh: counted.map(\.outWh).reduce(0, +))
        }
        let slots = row.bars.map { bar -> Reading in
            switch bar.kind {
            case .measured, .gaps, .soFar: return Self.reading(node, inWh: bar.inWh, outWh: bar.outWh)
            case .unrecorded: return none(node, saying: NodeWords.text("Nothing recorded"))
            case .waiting, .ahead: return none(node, saying: NodeWords.text("Not read yet"))
            }
        }
        let now = MonthKey.of(nowMs, calendar: calendar)
        let tags = period.days.map { slot -> String in
            if period.isYear { return (MonthKey(slot.key)?.title(now: now) ?? slot.key).uppercased() }
            return SavingsGlance.dayText(slot.key, calendar: calendar).uppercased()
        }
        return NodeHistoryGlance(reading: reading, slots: slots, tags: tags, note: row.known ? row.note : nil)
    }

    /// One day from its energy; nil while the box has not said.
    public static func day(_ node: EnergyNode, energy: EnergyToday?, problem: String?) -> NodeHistoryGlance {
        guard let e = energy else {
            return NodeHistoryGlance(reading: problem.map { none(node, saying: $0) } ?? shape(node), slots: [], tags: [], note: nil)
        }
        return NodeHistoryGlance(reading: reading(node, inWh: e.inWh, outWh: e.outWh), slots: [], tags: [], note: DayWords.missing(e))
    }

    /// The car from its ledger, one way only.
    public static func car(wh: Double?, problem: String?) -> NodeHistoryGlance {
        guard let wh else {
            return NodeHistoryGlance(reading: problem.map { none(.car, saying: $0) } ?? shape(.car), slots: [], tags: [], note: nil)
        }
        return NodeHistoryGlance(reading: reading(.car, inWh: wh, outWh: 0), slots: [], tags: [], note: nil)
    }

    /// What the figure counts, in the words History's rows use.
    public static func word(_ node: EnergyNode) -> String {
        switch node {
        case .solar: return NodeWords.text("Made")
        case .home: return NodeWords.text("Used")
        case .battery, .car: return NodeWords.text("Charged")
        case .grid: return NodeWords.text("Bought")
        }
    }

    /// The battery's and the grid's other way: "Discharged 28 kWh".
    static func other(_ node: EnergyNode, _ outWh: Double) -> String? {
        switch node {
        case .battery: return NodeWords.format("Discharged %@", AppWords.energy(outWh))
        case .grid: return NodeWords.format("Sold %@", AppWords.energy(outWh))
        case .solar, .home, .car: return nil
        }
    }

    /// "31,2 kWh" as its figure and its unit.
    static func parts(_ energy: String) -> (figure: String, unit: String) {
        guard let space = energy.firstIndex(of: "\u{00A0}") else { return (energy, "") }
        return (String(energy[..<space]), String(energy[energy.index(after: space)...]))
    }
}
