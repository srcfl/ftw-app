import Foundation
import Testing
@testable import FTWDemo
@testable import FTWKit

/// The demo box answers `GET /api/energy/daily` as Core does: the last N
/// days, or a calendar month by name, each day from its own midnight, with
/// its coverage and a missing flow as null. Its twin is
/// `androidApp/demo/.../SimulatedDaysTests.kt`; both hold the same facts.
@MainActor
@Suite struct SimulatedDaysTests {
    /// 28 October 2026, 12:00 in Stockholm: the week the clocks went back.
    static let now: Double = 1_793_185_200_000

    func box() -> SimulatedBox {
        SimulatedBox(scheduler: ManualScheduler(nowMs: Self.now), house: SimulatedHouse(timeZone: CarTextTests.stockholm))
    }

    func days(_ answer: (Int, JSON)) -> [JSON] { answer.1["days"]?.array ?? [] }

    @Test func theDailyLedgerAnswersDaysAndMonths() {
        let b = box()
        let week = days(b.dailyEnergy(query: ["days": "7"], nowMs: Self.now))
        #expect(week.compactMap { $0["day"]?.string } == ["2026-10-22", "2026-10-23", "2026-10-24", "2026-10-25", "2026-10-26", "2026-10-27", "2026-10-28"])
        #expect(week[3]["period_ms"]?.number == 90_000_000.0)
        #expect(week[6]["period_ms"]?.number == 43_200_000.0)
        #expect(week[6]["coverage_ms"]?.number == 43_200_000.0)
        #expect(b.dailyEnergy(query: [:], nowMs: Self.now).1["tz"]?.string == "Europe/Stockholm")

        // This month so far, and a month that is over whole.
        #expect(days(b.dailyEnergy(query: ["month": "2026-10"], nowMs: Self.now)).count == 28)
        let september = days(b.dailyEnergy(query: ["month": "2026-09"], nowMs: Self.now))
        #expect(september.count == 30)
        #expect(september.first?["day"]?.string == "2026-09-01")
        #expect(september.allSatisfy { $0["period_ms"]?.number == 86_400_000 })

        // Nine days back has gaps; 23 days back lacks the sun.
        let october = days(b.dailyEnergy(query: ["month": "2026-10"], nowMs: Self.now))
        #expect(october[18]["coverage_ms"]?.number == (0.7 * 86_400_000).rounded())
        #expect(october[4]["pv_wh"] == .null)
        #expect(october[4]["history_quality"]?.string == "incomplete")
        #expect(october[4]["load_wh"]?.number != nil)

        // Before the demo home's FTW came in, the box holds nothing.
        let july = days(b.dailyEnergy(query: ["month": "2026-07"], nowMs: Self.now))
        #expect(july.count == 31)
        #expect(july.allSatisfy { $0["load_wh"] == .null && $0["coverage_ms"]?.number == 0 })

        #expect(b.dailyEnergy(query: ["month": "2026-11"], nowMs: Self.now).0 == 400)

        // A box from before Core 0.164 reads no month.
        b.readsMonths = false
        #expect(days(b.dailyEnergy(query: ["month": "2026-09"], nowMs: Self.now)).last?["day"]?.string == "2026-10-28")
        #expect(days(b.dailyEnergy(query: ["month": "2026-09"], nowMs: Self.now)).count == 7)
    }

    /// Today, and every day the tiles cover, comes from the tiles' own
    /// buckets: the house without the car, as Core's consumer use and its
    /// daily `load_wh` both are.
    @Test func theDaysTheTilesCoverComeFromTheirBuckets() throws {
        let b = box()
        let today = try #require(days(b.dailyEnergy(query: ["days": "1"], nowMs: Self.now)).first)
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = CarTextTests.stockholm
        let midnight = cal.startOfDay(for: Date(timeIntervalSince1970: Self.now / 1000)).timeIntervalSince1970 * 1000
        var load = 0.0
        var t = midnight
        while t + 300_000 <= Self.now {
            if let x = b.house.bucket(t, nowMs: Self.now) { load += max(0, x.load.rounded()) / 12 }
            t += 300_000
        }
        #expect(abs((today["load_wh"]?.number ?? -1) - load) < 0.001)
        // 02:00, the car charging: the house's load holds none of it.
        let night = try #require(b.house.bucket(midnight + 2 * 3_600_000, nowMs: Self.now))
        #expect(night.ev > 0)
        #expect(night.load < night.ev)
    }

    /// The car's ledger in buckets of the asked length from `since`.
    @Test func theCarsLedgerKeepsTheAskedBucket() {
        let b = box()
        let since = Self.now - 12 * 3_600_000 - 2 * 86_400_000
        let rows = b.carEnergyRows(sinceMs: since, untilMs: Self.now, bucketMs: SimulatedBox.bucketMs("1440m"))
        #expect(!rows.isEmpty)
        #expect(rows.allSatisfy { r in
            let start = r["bucket_start_ms"]?.number ?? -1
            return [since, since + 86_400_000, since + 2 * 86_400_000].contains(start) && r["bucket_len_ms"]?.number == 86_400_000
        })
        #expect(SimulatedBox.bucketMs("1h") == 3_600_000)
        #expect(SimulatedBox.bucketMs("25h") == 90_000_000.0)
        #expect(SimulatedBox.bucketMs(nil) == 3_600_000)
    }
}
