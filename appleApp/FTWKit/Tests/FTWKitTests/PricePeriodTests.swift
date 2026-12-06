import Foundation
import Testing
@testable import FTWKit
@testable import FTWWire
@testable import FTWDemo
import FTWShared

/// The price view's history (HannesB's design, Fredrik 5 Dec 2026): which
/// days or months a step shows, what they are held against, and the box's
/// own rows for them, never filled where it holds nothing.
@MainActor
@Suite struct PricePeriodTests {
    /// Mon 12 Oct 2026, 12:00 in Stockholm.
    static let t = CarTextTests.t
    let scheduler = ManualScheduler(nowMs: PricePeriodTests.t)
    let shared = AppGroupFiles(directory: URL(fileURLWithPath: NSTemporaryDirectory()).appendingPathComponent("ftw-price-period-\(UUID().uuidString)"))

    var calendar: Calendar { ZoneClock.of(CarTextTests.stockholm).calendar }

    func ms(_ y: Int, _ m: Int, _ d: Int) -> Double {
        calendar.date(from: DateComponents(year: y, month: m, day: d))!.timeIntervalSince1970 * 1000
    }

    func en<T>(_ body: () -> T) -> T { AppWords.$language.withValue(.en, operation: body) }

    // MARK: Periods

    /// One step back is yesterday, the seven or thirty days to yesterday,
    /// or the twelve whole months before this one; each held against as
    /// long a stretch before it.
    @Test func eachSpanEndsBeforeToday() {
        let day = PricePeriod.make(.day, back: 1, nowMs: Self.t, calendar: calendar)
        #expect(day.fromMs == ms(2026, 10, 11) && day.toMs == ms(2026, 10, 12) && day.beforeFromMs == ms(2026, 10, 10))
        #expect(day.edges == [ms(2026, 10, 11), ms(2026, 10, 12)])

        let week = PricePeriod.make(.week, back: 1, nowMs: Self.t, calendar: calendar)
        #expect(week.fromMs == ms(2026, 10, 5) && week.toMs == ms(2026, 10, 12) && week.beforeFromMs == ms(2026, 9, 28))
        #expect(week.edges.count == 8)

        let month = PricePeriod.make(.month, back: 1, nowMs: Self.t, calendar: calendar)
        #expect(month.fromMs == ms(2026, 9, 12) && month.toMs == ms(2026, 10, 12) && month.beforeFromMs == ms(2026, 8, 13))
        #expect(month.edges.count == 31)

        let year = PricePeriod.make(.year, back: 1, nowMs: Self.t, calendar: calendar)
        #expect(year.fromMs == ms(2025, 10, 1) && year.toMs == ms(2026, 10, 1) && year.beforeFromMs == ms(2024, 10, 1))
        #expect(year.edges.count == 13 && year.edges[1] == ms(2025, 11, 1))
        #expect(year.span.per == Contract.pricePerMonth && week.span.per == Contract.pricePerDay)
    }

    /// The arrows step a whole span, back no further than its reach and on
    /// no further than yesterday.
    @Test func stepsStayInsideTheirReach() {
        let week = PricePeriod.make(.week, back: 2, nowMs: Self.t, calendar: calendar)
        #expect(week.toMs == ms(2026, 10, 5) && week.fromMs == ms(2026, 9, 28))
        #expect(week.canStepBack && week.canStepForward)
        let newest = week.stepped(-5, nowMs: Self.t, calendar: calendar)
        #expect(newest.back == 1 && !newest.canStepForward)
        let oldest = week.stepped(100, nowMs: Self.t, calendar: calendar)
        #expect(oldest.back == PriceSpan.week.maxBack && !oldest.canStepBack)
        // The box's widest read holds the stretch and the one before.
        for span in PriceSpan.allCases {
            let p = PricePeriod.make(span, back: span.maxBack, nowMs: Self.t, calendar: calendar)
            #expect(p.edges.count - 1 <= (Contract.pricePerMaxRows[span.per] ?? 0) / 2, "\(span)")
        }
    }

    /// A day across the clock change is still midnight to midnight.
    @Test func aDayAcrossTheClockChangeKeepsItsMidnights() {
        let now = ms(2026, 10, 26) + 12 * 3_600_000
        let day = PricePeriod.make(.day, back: 1, nowMs: now, calendar: calendar)
        #expect(day.fromMs == ms(2026, 10, 25) && day.toMs - day.fromMs == 25 * 3_600_000)
        let week = PricePeriod.make(.week, back: 1, nowMs: now, calendar: calendar)
        #expect(week.edges.allSatisfy { calendar.component(.hour, from: Date(timeIntervalSince1970: $0 / 1000)) == 0 })
    }

    @Test func labelsNameTheStretch() {
        en {
            #expect(PricePeriod.make(.day, back: 1, nowMs: Self.t, calendar: calendar).label(calendar: calendar) == "SUN 11 OCT")
            #expect(PricePeriod.make(.week, back: 1, nowMs: Self.t, calendar: calendar).label(calendar: calendar) == "5 OCT – 11 OCT")
            #expect(PricePeriod.make(.month, back: 1, nowMs: Self.t, calendar: calendar).label(calendar: calendar) == "12 SEP – 11 OCT")
            #expect(PricePeriod.make(.year, back: 1, nowMs: Self.t, calendar: calendar).label(calendar: calendar) == "OCT 2025 – SEP 2026")
        }
        AppWords.$language.withValue(.sv) {
            #expect(PricePeriod.make(.day, back: 1, nowMs: Self.t, calendar: calendar).label(calendar: calendar) == "SÖN 11 OKT")
        }
    }

    /// Weekdays under a week, every seventh day under thirty, a letter per
    /// month under a year, each at its point's middle.
    @Test func ticksSitUnderTheirPoints() {
        en {
            let week = PricePeriod.make(.week, back: 1, nowMs: Self.t, calendar: calendar).ticks(calendar: calendar)
            #expect(week.map(\.1) == ["MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"])
            #expect(week.first?.0 == 0.5 && week.last?.0 == 6.5)
            let month = PricePeriod.make(.month, back: 1, nowMs: Self.t, calendar: calendar).ticks(calendar: calendar)
            #expect(month.map(\.1) == ["12", "19", "26", "3", "11"])
            let year = PricePeriod.make(.year, back: 1, nowMs: Self.t, calendar: calendar).ticks(calendar: calendar)
            #expect(year.map(\.1).joined() == "ONDJFMAMJJAS")
            #expect(PricePeriod.make(.day, back: 1, nowMs: Self.t, calendar: calendar).ticks(calendar: calendar).isEmpty)
        }
    }

    /// The rows split into the stretch and the one before; a point per day
    /// the box answered, a gap where it did not.
    @Test func pointsComeFromTheBoxsRowsAlone() {
        let week = PricePeriod.make(.week, back: 1, nowMs: Self.t, calendar: calendar)
        func row(_ start: Double, covered: Double, mean: Double?) -> PriceSummary.Row {
            PriceSummary.Row(startMs: start, endMs: start + 86_400_000, coveredMs: covered,
                             spot: nil, total: mean.map { PriceSummary.Stats(meanMinor: $0, minMinor: $0, maxMinor: $0, minStartMs: start, maxStartMs: start) })
        }
        let rows = week.edges.dropLast().enumerated().compactMap { i, start -> PriceSummary.Row? in
            i == 3 ? nil : row(start, covered: i == 1 ? 3_600_000 : 86_400_000, mean: 100 + Double(i))
        } + [row(week.beforeFromMs, covered: 86_400_000, mean: 50)]
        let summary = PriceSummary(zone: "SE3", currency: "SEK", tz: "Europe/Stockholm", per: "day", rows: rows)
        let split = week.split(summary)
        #expect(split.now.count == 6 && split.before.count == 1)
        let points = en { week.points(summary, shown: PriceShown(fees: true, vat: true), vatPermille: 250, calendar: calendar) }
        #expect(points.count == 7)
        #expect(points[0].minor == 100 && !points[0].partial && points[0].name == "MON 5 OCT")
        #expect(points[1].partial)
        #expect(points[3].minor == nil && points[3].name == "THU 8 OCT")
    }

    /// Today and tomorrow carry both midnights on their axis.
    @Test func aDayChartHasBothMidnights() {
        let clock = ZoneClock.of(CarTextTests.stockholm)
        let from = ms(2026, 10, 12), to = ms(2026, 10, 13)
        let slots = (0..<96).map { PriceSlot(startMs: from + Double($0) * 900_000, durationMs: 900_000, spotMinor: 50, totalMinor: 100 + Double($0)) }
        let chart = PriceDay.chart(slots, fromMs: from, toMs: to, nowMs: Self.t, plan: nil, currency: "SEK", clock: clock)
        #expect(chart.hours.first?.ms == from && chart.hours.last?.ms == to)
        #expect(chart.hours.first?.label == "00" && chart.hours.last?.label == "00")
        #expect(chart.nowIndex != nil)
        #expect(chart.domain.lower == max(0, (chart.minor.compactMap { $0 }.min() ?? 0) - 50))
    }

    // MARK: The box's rows

    func site() -> SiteModel {
        let site = SiteModel(siteId: "home", build: "test", ua: "test", scheduler: scheduler, files: nil, shared: shared)
        site.start()
        return site
    }

    func run(_ ms: Double, step: Double = 20) async {
        var left = ms
        while left > 0 {
            for _ in 0..<10 { await Task.yield() }
            scheduler.advance(min(step, left))
            left -= step
        }
        for _ in 0..<10 { await Task.yield() }
    }

    /// A stretch asks the box for itself and the stretch before in one
    /// read, by day or by month, and a day its own quarters beside.
    @Test func aStretchAsksTheBoxForItAndTheOneBefore() async throws {
        let site = self.site()
        let box = SimulatedBox(scheduler: scheduler, house: SimulatedHouse(timeZone: CarTextTests.stockholm))
        let history = PriceHistoryModel(site: site)
        site.connect(LoopbackCarrier(box: box, scheduler: scheduler))
        let day = PricePeriod.make(.day, back: 1, nowMs: Self.t, calendar: calendar)
        history.show(day)
        await run(3_000)

        #expect(history.available)
        #expect(box.summaryWindows.count == 1)
        #expect(box.summaryWindows.first?.0 == day.beforeFromMs...day.toMs)
        #expect(box.summaryWindows.first?.1 == Contract.pricePerDay)
        let summary = try #require(history.summary(day))
        #expect(summary.rows.count == 2 && summary.zone == "SE3")
        #expect(summary.rows.allSatisfy { $0.coveredMs == 86_400_000 && !$0.isPartial })
        let quarters = try #require(history.quarters(day))
        #expect(quarters.slots.count == 96)
        // The box's mean is the mean of the quarters it sent.
        let stats = try #require(PriceStats.of(quarters.slots, fromMs: day.fromMs, toMs: day.toMs))
        let row = try #require(day.split(summary).now.first?.total)
        #expect(abs(stats.meanMinor - row.meanMinor) < 0.5)
        #expect(stats.minMinor == row.minMinor && stats.maxMinor == row.maxMinor)

        // A year asks by month; a step back to a stretch already read asks
        // nothing more.
        let year = PricePeriod.make(.year, back: 1, nowMs: Self.t, calendar: calendar)
        history.show(year)
        await run(2_000)
        #expect(box.summaryWindows.last?.1 == Contract.pricePerMonth)
        #expect(history.summary(year)?.rows.count == 24)
        history.show(day)
        await run(2_000)
        #expect(box.summaryWindows.count == 2)
    }

    /// The day that lost six hours comes back partial, and a stretch from
    /// before the box came in is empty: neither is filled.
    @Test func partAndNothingStayWhatTheyAre() async throws {
        let site = self.site()
        let box = SimulatedBox(scheduler: scheduler, house: SimulatedHouse(timeZone: CarTextTests.stockholm))
        let history = PriceHistoryModel(site: site)
        site.connect(LoopbackCarrier(box: box, scheduler: scheduler))
        let lost = PricePeriod.make(.day, back: SimulatedBox.dayWithoutPrices, nowMs: Self.t, calendar: calendar)
        history.show(lost)
        await run(3_000)
        let row = try #require(history.summary(lost).flatMap { lost.split($0).now.first })
        #expect(row.isPartial && row.coveredMs == 18 * 3_600_000)
        #expect(history.quarters(lost)?.slots.count == 72)

        let year = PricePeriod.make(.year, back: 2, nowMs: Self.t, calendar: calendar)
        history.show(year)
        await run(2_000)
        let rows = try #require(history.summary(year)?.rows)
        #expect(rows.allSatisfy { $0.isEmpty })
        let stats = PriceStats.of(rows, shown: PriceShown(fees: true, vat: true), vatPermille: 250)
        #expect(stats == nil)
    }

    /// A phone away from home asks for the box's own days and months. Cut at
    /// the phone's midnight, a year spans a row more than the box sends, and
    /// days miss their rows.
    @Test func aPhoneAwayAsksForTheBoxsOwnDaysAndMonths() async throws {
        let away = try #require(TimeZone(secondsFromGMT: -5 * 3_600))
        let site = self.site()
        let box = SimulatedBox(scheduler: scheduler, house: SimulatedHouse(timeZone: CarTextTests.stockholm))
        let history = PriceHistoryModel(site: site, phone: away)
        #expect(history.calendar.timeZone == away)
        site.connect(LoopbackCarrier(box: box, scheduler: scheduler))
        await run(2_000)
        let home = history.calendar
        #expect(home.timeZone.identifier == CarTextTests.stockholm.identifier)

        // The phone's own year is too wide for the box.
        let phoneYear = PricePeriod.make(.year, back: 1, nowMs: Self.t, calendar: EVText.calendar(away))
        guard case .failure(let no) = box.priceSummary(from: phoneYear.beforeFromMs, to: phoneYear.toMs, per: Contract.pricePerMonth) else {
            Issue.record("a year cut at the phone's midnight was answered"); return
        }
        #expect(no.code == "E_RANGE_TOO_LARGE")

        // The household's year is 24 whole months of the box's, and lands.
        let year = PricePeriod.make(.year, back: 1, nowMs: Self.t, calendar: home)
        #expect(year.beforeFromMs == ms(2024, 10, 1) && year.fromMs == ms(2025, 10, 1) && year.toMs == ms(2026, 10, 1))
        history.show(year)
        await run(2_000)
        #expect(box.summaryWindows.last?.0 == year.beforeFromMs...year.toMs)
        #expect(history.summary(year)?.rows.count == 24)
        #expect(history.problem == nil)

        // Day and Week start at the box's midnight, and each day finds its row.
        let day = PricePeriod.make(.day, back: 1, nowMs: Self.t, calendar: home)
        #expect(day.fromMs == ms(2026, 10, 11) && day.toMs == ms(2026, 10, 12))
        let week = PricePeriod.make(.week, back: 1, nowMs: Self.t, calendar: home)
        #expect(week.fromMs == ms(2026, 10, 5))
        let midnights = week.edges.map { home.dateComponents([.hour, .minute], from: Date(timeIntervalSince1970: $0 / 1000)) }
        #expect(midnights.allSatisfy { $0.hour == 0 && $0.minute == 0 })
        history.show(week)
        await run(2_000)
        let summary = try #require(history.summary(week))
        let points = week.points(summary, shown: PriceShown(fees: true, vat: true), vatPermille: 250, calendar: home)
        #expect(points.count == 7)
        #expect(points.allSatisfy { $0.minor != nil })
    }

    /// A box without the summary is never asked, and the view knows.
    @Test func anOlderBoxIsNotAsked() async throws {
        let site = self.site()
        let box = SimulatedBox(scheduler: scheduler, house: SimulatedHouse(timeZone: CarTextTests.stockholm))
        box.summarizesPrices = false
        let history = PriceHistoryModel(site: site)
        site.connect(LoopbackCarrier(box: box, scheduler: scheduler))
        history.show(PricePeriod.make(.week, back: 1, nowMs: Self.t, calendar: calendar))
        await run(3_000)
        #expect(!history.available)
        #expect(box.summaryWindows.isEmpty)
        #expect(history.problem == nil)
    }

    /// The demo refuses what Core refuses, with the registry's limit.
    @Test func theDemoRefusesTooWideAStretch() throws {
        let box = SimulatedBox(scheduler: scheduler, house: SimulatedHouse(timeZone: CarTextTests.stockholm))
        let from = ms(2026, 8, 1), to = ms(2026, 10, 12)
        guard case .failure(let no) = box.priceSummary(from: from, to: to, per: Contract.pricePerDay) else {
            Issue.record("71 days were answered"); return
        }
        #expect(no.code == "E_RANGE_TOO_LARGE")
        let limit = no.args.first(where: { $0.0 == "maxRows" })?.1
        #expect(limit == .int(Contract.pricePerMaxRows[Contract.pricePerDay] ?? 0))
        guard case .failure(let field) = box.priceSummary(from: to, to: from, per: Contract.pricePerDay) else {
            Issue.record("a backward window was answered"); return
        }
        #expect(field.code == "E_UNKNOWN_OP")
    }

    // MARK: Words

    /// Every sentence the price view says has its Swedish.
    @Test func everyPriceViewWordHasSwedish() throws {
        let here = URL(fileURLWithPath: #filePath).deletingLastPathComponent()
        let view = try String(contentsOf: here.appendingPathComponent("../../../FTW/UI/PriceView.swift").standardizedFileURL, encoding: .utf8)
        let period = try String(contentsOf: here.appendingPathComponent("../../Sources/FTWKit/Format/PricePeriod.swift").standardizedFileURL, encoding: .utf8)
        let model = try String(contentsOf: here.appendingPathComponent("../../Sources/FTWKit/State/PriceHistoryModel.swift").standardizedFileURL, encoding: .utf8)
        let said = try Regex(#"(?:\bL\(|NodeWords\.(?:text|format)\()"((?:[^"\\]|\\.)*)""#)
        let words = Set((view + period + model).matches(of: said).compactMap { $0.output[1].substring.map(String.init) })
        #expect(words.count > 25)
        for word in words {
            #expect(NodeWords.sv[word] != nil || AppWords.sv[word] != nil, "no Swedish for \"\(word)\"")
        }
    }
}
