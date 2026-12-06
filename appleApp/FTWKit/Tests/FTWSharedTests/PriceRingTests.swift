import Foundation
import Testing
@testable import FTWShared

/// The price view's three rings and its longer stretches (HannesB's
/// design, Fredrik 5 Dec 2026): a stretch's figures against the one before,
/// and a week, a month or a year as a point per day or month that never
/// fills what the box does not hold.
@Suite struct PriceRingTests {
    static let hour = 3_600_000.0

    func slot(_ h: Double, _ minor: Double, hours: Double = 0.25) -> PriceSlot {
        PriceSlot(startMs: h * Self.hour, durationMs: hours * Self.hour, spotMinor: minor, totalMinor: minor)
    }

    func row(_ day: Double, covered: Double = 24, mean: Double?, lo: Double = 0, hi: Double = 0, spot: Double? = nil) -> PriceSummary.Row {
        let start = day * 24 * Self.hour
        return PriceSummary.Row(
            startMs: start, endMs: start + 24 * Self.hour, coveredMs: covered * Self.hour,
            spot: spot.map { PriceSummary.Stats(meanMinor: $0, minMinor: $0, maxMinor: $0, minStartMs: start, maxStartMs: start) },
            total: mean.map { PriceSummary.Stats(meanMinor: $0, minMinor: lo, maxMinor: hi, minStartMs: start, maxStartMs: start) })
    }

    // MARK: Stats

    /// An hour counts four quarters, and a slot that starts outside the
    /// window counts nothing, as the box weighs its own.
    @Test func slotsWeighByTheirLengthInsideTheWindow() throws {
        let slots = [slot(-1, 900, hours: 1), slot(0, 100, hours: 1), slot(1, 200), slot(1.25, 300), slot(2, 999, hours: 1)]
        let stats = try #require(PriceStats.of(slots, fromMs: 0, toMs: 2 * Self.hour))
        #expect(stats.coveredMs == 1.5 * Self.hour)
        #expect(abs(stats.meanMinor - (100 * 4 + 200 + 300) / 6) < 1e-9)
        #expect(stats.minMinor == 100 && stats.maxMinor == 300)
        #expect(PriceStats.of(slots, fromMs: 10 * Self.hour, toMs: 11 * Self.hour) == nil)
    }

    /// Each row weighs by the time it holds prices for; a row with none
    /// adds nothing, and lowest and highest are the stretch's own.
    @Test func rowsWeighByWhatTheyCover() throws {
        let rows = [row(0, mean: 100, lo: 40, hi: 300), row(1, covered: 6, mean: 500, lo: 200, hi: 900), row(2, covered: 0, mean: nil)]
        let stats = try #require(PriceStats.of(rows, shown: PriceShown(fees: true, vat: true), vatPermille: 250))
        #expect(abs(stats.meanMinor - (100 * 24 + 500 * 6) / 30) < 1e-9)
        #expect(stats.minMinor == 40 && stats.maxMinor == 900)
        #expect(stats.coveredMs == 30 * Self.hour)
        #expect(PriceStats.of([row(2, covered: 0, mean: nil)], shown: PriceShown(fees: true, vat: true), vatPermille: 250) == nil)
    }

    /// A row reads in the price this phone shows, at the box's own rate.
    @Test func aRowTakesThePriceShown() throws {
        let r = row(0, mean: 125, lo: 125, hi: 125, spot: 40)
        #expect(PriceShown(fees: true, vat: true).stats(r, vatPermille: 250)?.meanMinor == 125)
        #expect(PriceShown(fees: true, vat: false).stats(r, vatPermille: 250)?.meanMinor == 100)
        #expect(PriceShown(fees: false, vat: true).stats(r, vatPermille: 250)?.meanMinor == 50)
        #expect(PriceShown(fees: false, vat: false).stats(r, vatPermille: 250)?.meanMinor == 40)
        #expect(PriceShown(fees: true, vat: true).stats(row(1, covered: 0, mean: nil), vatPermille: 250) == nil)
    }

    // MARK: Rings

    /// Cheaper than before fills part of the ring; dearer fills it and
    /// lays the excess on top, never past a second turn.
    @Test func theRingFillsAsFarAsThisIsOfThat() {
        let cheaper = PriceRing.make(.mean, value: 350, before: 412, currency: "SEK")
        #expect(abs(cheaper.fill - 350.0 / 412) < 1e-9 && cheaper.over == 0)
        #expect(cheaper.figure == "350")
        #expect(cheaper.change == "−15 %")
        #expect(cheaper.was == PriceWord.was.format("412"))
        #expect(cheaper.name == PriceWord.average.text)

        let dearer = PriceRing.make(.highest, value: 600, before: 400, currency: "SEK")
        #expect(dearer.fill == 1 && dearer.over == 0.5)
        #expect(dearer.change == "+50 %")
        #expect(PriceRing.make(.highest, value: 1_000, before: 100, currency: "SEK").over == 1)

        #expect(PriceRing.make(.lowest, value: 400, before: 400, currency: "SEK").change == PriceWord.noChange.text)
    }

    /// A stretch before at zero or below gives no share: the ring stays
    /// empty and the change is told in money, with a true minus.
    @Test func noShareAgainstZeroOrBelow() {
        let ring = PriceRing.make(.lowest, value: 120, before: -30, currency: "SEK")
        #expect(ring.fill == 0 && ring.over == 0)
        #expect(ring.change == "+150 öre")
        #expect(ring.was == PriceWord.was.format("−30,0") || ring.was == PriceWord.was.format("−30.0"))
        let below = PriceRing.make(.lowest, value: -20, before: 100, currency: "SEK")
        #expect(below.fill == 0 && below.change == "−120 öre")
        #expect(below.figure.hasPrefix("−"))
    }

    /// With nothing before, the ring says its figure alone; with nothing
    /// now, there are no rings.
    @Test func withoutAStretchBeforeTheRingIsAFigure() throws {
        let alone = PriceRing.make(.mean, value: 200, before: nil, currency: "SEK")
        #expect(alone.fill == 0 && alone.change.isEmpty && alone.was.isEmpty)
        #expect(PriceRing.three(nil, before: nil, currency: "SEK") == nil)
        let three = try #require(PriceRing.three(PriceStats(meanMinor: 200, minMinor: 50, maxMinor: 500, coveredMs: 1), before: nil, currency: "SEK"))
        #expect(three.map(\.kind) == [.mean, .lowest, .highest])
        #expect(Set(three.map(\.name)).count == 3)
    }

    // MARK: Series

    /// A point the box holds part of is marked and says so; one it holds
    /// nothing for stays a gap, and the scale stands on zero.
    @Test func aSeriesMarksPartAndNeverFillsAGap() {
        let points = [
            PriceChart.Point(minor: 120, partial: false, name: "MON 5 OCT"),
            PriceChart.Point(minor: 90, partial: true, name: "TUE 6 OCT"),
            PriceChart.Point(minor: nil, partial: false, name: "WED 7 OCT"),
            PriceChart.Point(minor: 300, partial: false, name: "THU 8 OCT"),
        ]
        let chart = PriceChart.series(points, meanMinor: 170, ticks: [(0.5, "M"), (1.5, "T")], caption: "CURVE", currency: "SEK")
        #expect(chart.minor == [120, 90, nil, 300])
        #expect(chart.partial == [false, true, false, false])
        // The foot stands 50 under the cheapest price (90), as drawn.
        #expect(chart.domain.lower == 40)
        #expect(chart.domain.upper >= 300)
        #expect(chart.figure[2] == "—")
        #expect(chart.doing[1] == PriceWord.partly.text)
        #expect(chart.doing[2] == PriceWord.noPrices.text)
        #expect(chart.doing[0].isEmpty)
        #expect(chart.thirds[2] == nil && chart.thirds[3] == .dear && chart.thirds[1] == .cheap)
        #expect(chart.when[3] == "THU 8 OCT · " + PriceChart.averageWord)
        #expect(chart.when(0...1) == "MON 5 OCT – TUE 6 OCT")
        #expect(chart.mean(1...2) == 90)
        #expect(chart.meanText == "170")
        #expect(chart.cheapestText == "CURVE")
        #expect(chart.nowIndex == nil)
        #expect(chart.hours.map(\.label) == ["M", "T"])
        #expect(chart.landmarks.contains(3) && chart.landmarks.contains(1))
        #expect(chart.high == nil && chart.low == nil)
    }

    /// A price below zero says so under a finger.
    @Test func aSeriesSaysWhenYouArePaid() {
        let chart = PriceChart.series([PriceChart.Point(minor: -10, partial: true, name: "SUN")], meanMinor: -10, ticks: [], caption: "", currency: "SEK")
        #expect(chart.doing[0] == PriceWord.partly.text + " · " + PriceWord.paid.text)
        #expect(chart.domain.lower < 0)
    }
}
