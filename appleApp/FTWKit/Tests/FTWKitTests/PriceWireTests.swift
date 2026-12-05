import Foundation
import Testing
@testable import FTWKit
@testable import FTWWire

/// The box's answer to `price.get`, as srcfl/ftw#1949 sends it: the slots,
/// and the VAT rate the box taxed the totals at, in permille.
@Suite struct PriceWireTests {
    func answer(_ extra: [(String, CBOR)]) -> CBOR {
        .map([
            ("zone", .text("SE3")), ("currency", .text("SEK")), ("stale", .bool(false)),
            ("slots", .array([.map([("startMs", .int(1_800_000_000_000)), ("durationMs", .int(900_000)), ("spotMinor", .int(249)), ("totalMinor", .int(462))])])),
        ] + extra)
    }

    @Test func theAnswerCarriesTheBoxsVATRate() {
        let p = Prices(answer([("vatPermille", .int(255))]))
        #expect(p.vatPermille == 255)
        #expect(p.slots.first?.spotMinor == 249 && p.slots.first?.totalMinor == 462)
        // Zero is a rate.
        #expect(Prices(answer([("vatPermille", .int(0))])).vatPermille == 0)
    }

    /// An older box leaves it out: the rate is unknown, not zero.
    @Test func anOlderBoxSaysNoRate() {
        #expect(Prices(answer([])).vatPermille == nil)
    }
}

/// `price.summary` as Core's own encoder writes it (srcfl/ftw#2183): the
/// frames in `price-summary-vectors.json` came from Core's protocol and
/// appwire packages, so this parse is held to the box's bytes, not to
/// itself.
@Suite struct PriceSummaryWireTests {
    struct Vectors: Decodable {
        struct Frame: Decodable {
            let name: String
            let t: String
            let id: UInt32
            let lane: UInt8
            let bucket: Int
            let bytes: String
        }
        let frames: [Frame]
    }

    let frames: [Vectors.Frame]
    let expected: [String: [String: Any]]

    init() throws {
        let url = try #require(Bundle.module.url(forResource: "price-summary-vectors", withExtension: "json", subdirectory: "Resources"))
        let data = try Data(contentsOf: url)
        frames = try JSONDecoder().decode(Vectors.self, from: data).frames
        let raw = try #require(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        var byName = [String: [String: Any]]()
        for f in raw["frames"] as? [[String: Any]] ?? [] {
            byName[f["name"] as? String ?? ""] = f["expected"] as? [String: Any]
        }
        expected = byName
    }

    func decoded(_ name: String) throws -> (Vectors.Frame, Envelope) {
        let f = try #require(frames.first { $0.name == name })
        let wire = Bytes(hex: f.bytes)
        #expect(wire.count == f.bucket)
        let frame = try FTWWire.Frame.decode(wire)
        #expect(frame.lane == f.lane)
        #expect(frame.envelope.t == f.t)
        #expect(frame.envelope.id == f.id)
        return (f, frame.envelope)
    }

    func stats(_ s: PriceSummary.Stats?, _ want: Any?) {
        guard let want = want as? [String: Any] else {
            #expect(s == nil)
            return
        }
        #expect(s?.meanMinor == (want["meanMinor"] as? NSNumber)?.doubleValue)
        #expect(s?.minMinor == (want["minMinor"] as? NSNumber)?.doubleValue)
        #expect(s?.maxMinor == (want["maxMinor"] as? NSNumber)?.doubleValue)
        #expect(s?.minStartMs == (want["minStartMs"] as? NSNumber)?.doubleValue)
        #expect(s?.maxStartMs == (want["maxStartMs"] as? NSNumber)?.doubleValue)
    }

    func check(_ name: String) throws -> PriceSummary {
        let (_, env) = try decoded(name)
        let s = PriceSummary(try #require(env.b))
        let want = try #require(expected[name])
        #expect(s.zone == want["zone"] as? String)
        #expect(s.currency == want["currency"] as? String)
        #expect(s.tz == want["tz"] as? String)
        #expect(s.per == want["per"] as? String)
        let rows = want["rows"] as? [[String: Any]] ?? []
        #expect(s.rows.count == rows.count)
        for (row, w) in zip(s.rows, rows) {
            #expect(row.startMs == (w["startMs"] as? NSNumber)?.doubleValue)
            #expect(row.endMs == (w["endMs"] as? NSNumber)?.doubleValue)
            #expect(row.coveredMs == (w["coveredMs"] as? NSNumber)?.doubleValue)
            stats(row.spot, w["spot"])
            stats(row.total, w["total"])
        }
        return s
    }

    /// Whole days in the box's zone: a whole day, the 23-hour spring day
    /// priced in part with a spot price under zero the day before, and a
    /// day with no prices, which carries no figures at all.
    @Test func daysParseAsTheBoxWroteThem() throws {
        let s = try check("days")
        #expect(s.per == Contract.pricePerDay)
        #expect(s.rows.map(\.isPartial) == [false, true, false])
        #expect(s.rows.map(\.isEmpty) == [false, false, true])
        #expect(s.rows[0].spot?.minMinor ?? 0 < 0)
        #expect(s.rows[1].spanMs == 23 * 3_600_000)
    }

    @Test func monthsParseAsTheBoxWroteThem() throws {
        let s = try check("months")
        #expect(s.per == Contract.pricePerMonth)
        #expect(s.rows.count == 1 && !s.rows[0].isPartial && !s.rows[0].isEmpty)
    }

    /// Too wide a window: refused with the most rows the box gives.
    @Test func tooWideIsRefusedWithTheLimit() throws {
        let (_, env) = try decoded("too_large")
        let e = ErrorMsg(try #require(env.b))
        #expect(e.code == "E_RANGE_TOO_LARGE")
        #expect(!e.retryable)
        #expect(e.args["per"]?.string == Contract.pricePerDay)
        #expect(e.args["maxRows"]?.double == Double(Contract.pricePerMaxRows[Contract.pricePerDay]!))
    }
}
