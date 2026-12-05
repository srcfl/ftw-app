import Foundation
import Testing
@testable import FTWDemo
@testable import FTWKit
import FTWShared

/// A node's own History (Fredrik, 30 Nov 2026): History's row opens the node
/// over the days the tab shows, its arrows step them, a tap on a bar goes
/// one step in, and a look there never moves the tab.
@MainActor
@Suite struct NodeHistoryTests {
    static var calendar: Calendar { HistoryPeriodTests.calendar }
    static func at(_ y: Int, _ m: Int, _ d: Int, _ h: Int = 12, _ min: Int = 0) -> Double { HistoryPeriodTests.at(y, m, d, h, min) }

    /// A focus names its own days, so it means the same days after
    /// midnight; it steps as the tab's header does and goes in a level.
    @Test func aFocusNamesItsDaysStepsAndGoesIn() throws {
        let now = Self.at(2026, 11, 30, 9, 41)
        let c = Self.calendar

        let year = HistoryFocus.year(2026)
        let p = try #require(year.period(nowMs: now, calendar: c))
        #expect(p.isYear)
        #expect(year.span == .year)
        // A year's slot is its month; a month not begun opens nothing.
        #expect(year.into(9, nowMs: now, calendar: c) == .month(MonthKey(year: 2026, month: 10)))
        #expect(year.into(11, nowMs: now, calendar: c) == nil)
        #expect(year.steps(nowMs: now, earliest: nil, calendar: c) == MonthSteps(back: true, forward: false))
        #expect(year.stepped(-1, nowMs: now, calendar: c) == .year(2025))
        #expect(year.stepped(1, nowMs: now, calendar: c) == .year(2026))

        let october = HistoryFocus.month(MonthKey(year: 2026, month: 10))
        #expect(october.into(28, nowMs: now, calendar: c) == .day("2026-10-29"))
        #expect(october.steps(nowMs: now, earliest: MonthKey(year: 2026, month: 10), calendar: c) == MonthSteps(back: false, forward: true))
        #expect(october.stepped(1, nowMs: now, calendar: c) == .month(MonthKey(year: 2026, month: 11)))
        // This month's days after today have not begun.
        #expect(HistoryFocus.month(MonthKey(year: 2026, month: 12)).period(nowMs: now, calendar: c) == nil)

        // A week is the calendar week that holds the day it names, named by
        // its Monday; its days step by seven. Monday 30 Nov is its first.
        let week = HistoryFocus.week("2026-11-30")
        let days = try #require(week.period(nowMs: now, calendar: c))
        #expect(days.days.map(\.key).first == "2026-11-30")
        #expect(days.todayIndex == 0)
        #expect(week.stepped(-1, nowMs: now, calendar: c) == .week("2026-11-23"))
        #expect(HistoryFocus.week("2026-11-23").stepped(1, nowMs: now, calendar: c) == .week("2026-11-30"))
        #expect(week.steps(nowMs: now, earliest: nil, calendar: c) == MonthSteps(back: true, forward: false))
        #expect(HistoryFocus.week("2026-11-23").steps(nowMs: now, earliest: nil, calendar: c) == MonthSteps(back: true, forward: true))
        #expect(week.into(0, nowMs: now, calendar: c) == .day("2026-11-30"))
        #expect(week.into(1, nowMs: now, calendar: c) == nil)
        #expect(HistoryFocus.week("2026-11-26").period(nowMs: now, calendar: c)?.days.first?.key == "2026-11-23")
        let before = try #require(HistoryFocus.week("2026-11-23").period(nowMs: now, calendar: c))
        #expect(!before.isOpen)

        // A day is its own midnight to midnight, and goes no further in.
        let day = HistoryFocus.day("2026-10-25")
        let d = try #require(day.day(calendar: c))
        // The clocks turned back that night: 25 hours.
        #expect(d.lengthMs == 25 * 3_600_000)
        #expect(day.period(nowMs: now, calendar: c) == nil)
        #expect(day.into(0, nowMs: now, calendar: c) == nil)
        #expect(day.stepped(1, nowMs: now, calendar: c) == .day("2026-10-26"))
        #expect(HistoryFocus.day("2026-11-29").stepped(5, nowMs: now, calendar: c) == .day("2026-11-30"))
        #expect(HistoryFocus.day("2026-11-30").steps(nowMs: now, earliest: nil, calendar: c).forward == false)

        AppWords.$language.withValue(.sv) {
            #expect(year.title(nowMs: now, calendar: c) == "2026")
            #expect(october.title(nowMs: now, calendar: c) == "OKTOBER 2026")
            #expect(HistoryFocus.day("2026-11-29").title(nowMs: now, calendar: c) == "I GÅR · SÖN 29 NOV")
            #expect(day.title(nowMs: now, calendar: c) == "SÖN 25 OKT")
        }
    }

    /// The tab names what it shows the same way, so its row opens the node
    /// over the same days.
    @Test func theTabNamesWhatItShows() async throws {
        let w = ReturnRig()
        w.dial()
        await w.run(3_000)
        let m = w.home.nodes.periods
        let now = w.scheduler.nowMs
        let today = Savings.dayName(now, calendar: m.calendar)
        #expect(m.focus(nowMs: now) == .day(today))
        m.step(-1)
        #expect(m.focus(nowMs: now) == .day(HistoryPeriod.day(nowMs: now, back: 1, calendar: m.calendar).key))
        m.span = .week
        #expect(m.focus(nowMs: now) == .week(today))
        m.step(-1)
        #expect(m.focus(nowMs: now) == .week(HistoryPeriod.day(nowMs: now, back: 7, calendar: m.calendar).key))
        m.span = .month
        m.step(-1)
        #expect(m.focus(nowMs: now) == .month(MonthKey.of(now, calendar: m.calendar).adding(-1)))
        m.span = .year
        #expect(m.focus(nowMs: now) == .year(MonthKey.of(now, calendar: m.calendar).year))
    }

    /// A node's view asks for its own month beside the tab's week, and the
    /// tab still shows its week; once the view goes, nothing more is asked
    /// for it.
    @Test func aNodeViewAsksForItsOwnPeriodAndTheTabStays() async throws {
        // A Sunday: the calendar week is the last seven days.
        let w = ReturnRig(nowMs: CarTextTests.t + 6 * 86_400_000)
        w.dial()
        await w.run(3_000)
        let m = w.home.nodes.periods
        m.span = .week
        m.activate()
        await w.run(2_000)
        let daily = { w.box.receivedQueries.filter { $0.hasPrefix("GET /api/energy/daily") } }
        #expect(daily() == ["GET /api/energy/daily days=7"])

        let last = MonthKey.of(w.scheduler.nowMs, calendar: m.calendar).adding(-1)
        let viewer = UUID()
        // History's onDisappear as the node's view is pushed over it.
        m.deactivate()
        m.watch(.month(last), as: viewer)
        await w.run(2_000)
        #expect(daily().last == "GET /api/energy/daily month=\(last)")
        #expect(m.span == .week)
        let p = try #require(HistoryFocus.month(last).period(nowMs: w.scheduler.nowMs, calendar: m.calendar))
        let row = AppWords.$language.withValue(.en) { m.row(.battery, period: p, nowMs: w.scheduler.nowMs) }
        #expect(row.known)
        #expect(row.bars.allSatisfy { $0.kind == .measured || $0.kind == .gaps })

        // A month that is over is held: a second look asks nothing.
        m.watch(nil, as: viewer)
        m.watch(.month(last), as: viewer)
        await w.run(2_000)
        #expect(daily().count == 2)

        // Gone, and an hour later still nothing.
        m.watch(nil, as: viewer)
        await w.run(3_600_000, step: 10_000)
        #expect(daily().count == 2)
    }

    /// A node's view asks for a day before today beside the tab, which
    /// shows today.
    @Test func aNodeViewAsksForItsOwnDay() async throws {
        let w = ReturnRig()
        w.dial()
        await w.run(3_000)
        let past = w.home.nodes.pastDay
        let day = HistoryPeriod.day(nowMs: w.scheduler.nowMs, back: 3, calendar: w.home.nodes.periods.calendar)
        #expect(past.day == nil)
        past.watch(day, as: UUID())
        await w.run(3_000)
        #expect(past.held[day.key] != nil)
        #expect(past.day == nil)
        let e = try #require(past.energy(.solar, on: day))
        #expect(e.inWh > 0)
        #expect(past.samples(.solar, on: day).first?.startMs == day.startMs)
    }

    /// Core serves one history query at a time per session and ends the
    /// one it serves when a newer comes (Fredrik, 30 Nov 2026: every view
    /// said "Waiting for history" for a while). The node's timeline and a
    /// day before today, asked for together, both land at the first ask.
    @Test func historyQueriesGoOneAtATime() async throws {
        let w = ReturnRig()
        w.box.historyServeMs = 2_000
        w.dial()
        // The timeline's first ask is on the wire when a node view asks
        // for its own day.
        await w.run(1_000)
        let history = w.home.nodes.history
        #expect(history.loading)
        let past = w.home.nodes.pastDay
        let day = HistoryPeriod.day(nowMs: w.scheduler.nowMs, back: 3, calendar: w.home.nodes.periods.calendar)
        past.watch(day, as: UUID())
        await w.run(10_000)
        #expect(w.box.superseded == 0)
        #expect(history.loaded)
        #expect(history.problem == nil)
        #expect(past.held[day.key] != nil)
        #expect(past.problem(on: day) == nil)
    }

    /// A day before today asked for once is drawn at the next launch before
    /// the box says anything, and is never asked for again (Fredrik,
    /// 30 Nov 2026: History should never wait).
    @Test func aPastDayIsKeptForTheNextLaunch() async throws {
        let files = SealedFiles(directory: URL(fileURLWithPath: NSTemporaryDirectory()).appendingPathComponent("ftw-pastdays-\(UUID().uuidString)"), store: MemoryStore())
        let first = ReturnRig(files: files)
        first.dial()
        await first.run(3_000)
        let day = HistoryPeriod.day(nowMs: first.scheduler.nowMs, back: 3, calendar: first.home.nodes.periods.calendar)
        first.home.nodes.pastDay.watch(day, as: UUID())
        await first.run(3_000)
        let drawn = first.home.nodes.pastDay.samples(.solar, on: day)
        #expect(drawn.contains { $0.watts != nil })
        let energy = first.home.nodes.pastDay.energy(.solar, on: day)
        first.site.suspend()
        first.site.destroy()

        let second = ReturnRig(files: files, nowMs: first.scheduler.nowMs + 20 * 60_000)
        let past = second.home.nodes.pastDay
        #expect(past.samples(.solar, on: day) == drawn)
        #expect(past.energy(.solar, on: day) == energy)
        past.watch(day, as: UUID())
        second.dial()
        await second.run(3_000)
        // The timeline's 48 hours are asked for; the kept day is not.
        #expect(!second.box.historyWindows.isEmpty)
        #expect(!second.box.historyWindows.contains { $0.lowerBound == day.startMs })
        #expect(!second.box.receivedQueries.contains { $0.contains("/api/energy/history") && $0.contains(String(Int64(day.startMs))) })
        #expect(past.problem(on: day) == nil)
    }

    /// A session that closes with one query on the wire and one waiting
    /// leaves no turn behind: back from the background, both are asked
    /// again and land.
    @Test func aClosedSessionLeavesNoHistoryTurnBehind() async throws {
        let w = ReturnRig()
        w.box.historyServeMs = 2_000
        w.dial()
        await w.run(500)
        let past = w.home.nodes.pastDay
        let day = HistoryPeriod.day(nowMs: w.scheduler.nowMs, back: 3, calendar: w.home.nodes.periods.calendar)
        past.watch(day, as: UUID())
        await w.run(500)
        await w.away(5_000)
        await w.run(10_000)
        #expect(w.box.superseded == 0)
        #expect(w.home.nodes.history.loaded)
        #expect(past.held[day.key] != nil)
    }

    /// The figure is the sum of what the box recorded; under a finger each
    /// slot says its own, and a slot with no record says so.
    @Test func theGlanceSumsWhatWasRecorded() {
        let now = Self.at(2026, 11, 30, 9, 41)
        let p = HistoryFocus.week("2026-11-23").period(nowMs: now, calendar: Self.calendar)!
        let bars: [PeriodRow.Bar] = [
            .init(inWh: 4_000, outWh: 3_000, kind: .measured),
            .init(inWh: 0, outWh: 0, kind: .unrecorded),
            .init(inWh: 2_500, outWh: 2_000, kind: .gaps),
            .init(inWh: 0, outWh: 0, kind: .waiting),
            .init(inWh: 5_000, outWh: 4_000, kind: .measured),
            .init(inWh: 6_000, outWh: 5_000, kind: .measured),
            .init(inWh: 1_200, outWh: 300, kind: .soFar),
        ]
        let row = PeriodRow(node: .battery, line: "", note: "1 day not recorded", known: true, bars: bars, topWh: 6_000)
        AppWords.$language.withValue(.sv) {
            let g = NodeHistoryGlance.period(.battery, row: row, period: p, nowMs: now, calendar: Self.calendar)
            #expect(g.reading.figure == "19")
            #expect(g.reading.unit == "kWh")
            #expect(g.reading.word == "Laddat")
            #expect(g.reading.other == "Laddat ur 14\u{00A0}kWh")
            #expect(g.note == "1 day not recorded")
            #expect(g.slots[0].figure == "4,0")
            #expect(g.slots[1].figure == "—")
            #expect(g.slots[1].other == "Inget registrerat")
            #expect(g.slots[3].other == "Inte läst än")
            #expect(g.tags.first == "MÅN 23 NOV")
            #expect(g.tags.count == 7)

            let grid = NodeHistoryGlance.reading(.grid, inWh: 1_553_000, outWh: 243_000)
            #expect(grid.figure == "1553")
            #expect(grid.word == "Köpt")
            #expect(grid.other == "Sålt 243\u{00A0}kWh")
            #expect(NodeHistoryGlance.reading(.solar, inWh: 29_000, outWh: 0).other == nil)
        }
        // Not told yet: the shape, redacted.
        let waiting = PeriodRow(node: .solar, line: DayWords.shape(.solar), note: nil, known: false, bars: bars, topWh: 1_000)
        #expect(!NodeHistoryGlance.period(.solar, row: waiting, period: p, nowMs: now, calendar: Self.calendar).reading.known)
        // A year's slot says its month.
        let year = HistoryFocus.year(2026).period(nowMs: now, calendar: Self.calendar)!
        let yearRow = PeriodRow(node: .solar, line: "", note: nil, known: true, bars: year.days.map { _ in .init(inWh: 0, outWh: 0, kind: .ahead) }, topWh: 1_000)
        AppWords.$language.withValue(.sv) {
            #expect(NodeHistoryGlance.period(.solar, row: yearRow, period: year, nowMs: now, calendar: Self.calendar).tags[2] == "MARS")
        }
    }

    @Test func everyNewWordHasSwedish() {
        for en in ["Made", "Used", "Charged", "Bought", "Discharged %@", "Sold %@", "Opens this week's chart.", "Opens this month's chart.",
                   "Opens this year's chart.", "Opens this day.", "Opens this month.", "By day", "By month", "Through the day", "Not read yet"] {
            #expect(NodeWords.sv[en] != nil, "no Swedish for \"\(en)\"")
        }
    }
}
