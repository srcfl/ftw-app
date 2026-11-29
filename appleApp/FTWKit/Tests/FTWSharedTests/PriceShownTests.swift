import Foundation
import Testing
@testable import FTWShared

/// The price this phone shows. The box's numbers are Erik's morning: a
/// 462 öre total is 249 öre spot, 121 öre grid fee and tax, and 25 % VAT.
@Suite struct PriceShownTests {
    let slot = PriceSlot(startMs: 0, durationMs: 900_000, spotMinor: 249, totalMinor: 462)

    @Test func eachChoiceAtTheBoxsRate() {
        func shown(_ fees: Bool, _ vat: Bool) -> Double { PriceShown(fees: fees, vat: vat).minor(slot, vatPermille: 250) }
        #expect(shown(true, true) == 462)
        #expect(abs(shown(true, false) - 369.6) < 1e-9)
        #expect(abs(shown(false, true) - 311.25) < 1e-9)
        #expect(shown(false, false) == 249)
    }

    /// A box that does not say its rate: the total keeps its VAT and the
    /// spot price goes without, and the label says so.
    @Test func withoutTheRateTheLabelSaysWhatIsShown() {
        #expect(PriceShown(fees: true, vat: false).kind(vatPermille: nil) == .totalWithVAT)
        #expect(PriceShown(fees: false, vat: true).kind(vatPermille: nil) == .spotWithoutVAT)
        #expect(PriceShown(fees: false, vat: true).minor(slot, vatPermille: nil) == 249)
        #expect(PriceShown.label(.spotWithoutVAT) == "SPOT EXCL. VAT")
        // Zero VAT is a rate, not a missing one.
        #expect(PriceShown(fees: false, vat: true).kind(vatPermille: 0) == .spotWithVAT)
    }

    /// The charts draw the total, so the choice goes into it; the default
    /// leaves the answer as the box sent it.
    @Test func theChoiceGoesIntoTheTotal() {
        let prices = Prices(zone: "SE3", currency: "SEK", slots: [slot], stale: false, vatPermille: 250)
        #expect(PriceShown().apply(prices) == prices)
        #expect(PriceShown(fees: false, vat: false).apply(prices).slots[0].totalMinor == 249)
        #expect(PriceShown(fees: false, vat: false).apply(prices).slots[0].spotMinor == 249)
    }

    /// An answer kept from before the rate was on the wire still reads.
    @Test func aRecordWithoutTheRateStillReads() throws {
        let prices = Prices(zone: "SE3", currency: "SEK", slots: [slot], stale: false, vatPermille: 250)
        var json = try #require(JSONSerialization.jsonObject(with: JSONEncoder().encode(prices)) as? [String: Any])
        #expect(json["vatPermille"] as? Int == 250)
        json["vatPermille"] = nil
        let old = try JSONDecoder().decode(Prices.self, from: JSONSerialization.data(withJSONObject: json))
        #expect(old.vatPermille == nil && old.slots == prices.slots)
    }

    // MARK: The widget shows what the app shows

    func read(_ prices: Prices) -> CacheRead<PriceEntry> {
        let record = CacheRecord(siteId: "home", carrier: .tunnel, srcState: .live, readAtMs: 1_000, value: PriceEntry(fromMs: 0, prices: prices))
        return CacheRead(record: record, origin: .app)
    }

    /// xorath, 11 Nov 2026: he wants the spot price. The widget now shows it
    /// and names it, and keeps the reading's age and source.
    @Test func theWidgetShowsTheChosenPriceUnderItsName() throws {
        let prices = Prices(zone: "SE3", currency: "SEK", slots: [slot], stale: false, vatPermille: 250)
        let spot = PriceGlance.moment(read(prices), shown: PriceShown(fees: false, vat: false), atMs: 0)
        #expect(spot.current?.totalMinor == 249)
        #expect(spot.included == .spotOnly)
        #expect(spot.readAtMs == 1_000)
        #expect(spot.srcState == .live)
        let withVAT = PriceGlance.moment(read(prices), shown: PriceShown(fees: false, vat: true), atMs: 0)
        #expect(abs((withVAT.current?.totalMinor ?? 0) - 311.25) < 1e-9)
        #expect(withVAT.included == .vat)
        let moments = PriceGlance.moments(read(prices), shown: PriceShown(fees: false, vat: false), nowMs: 0)
        #expect(moments.first?.current?.totalMinor == 249)
        // The default is the box's total, named as the app names it.
        let total = PriceGlance.moment(read(prices), atMs: 0)
        #expect(total.current?.totalMinor == 462)
        #expect(total.included == .gridFeeAndVAT)
        let noVAT = PriceGlance.moment(read(prices), shown: PriceShown(fees: true, vat: false), atMs: 0)
        #expect(abs((noVAT.current?.totalMinor ?? 0) - 369.6) < 1e-9)
        #expect(noVAT.included == .gridFee)
    }

    /// Up to 0.6.13 the choice sat where no widget could read it. It moves
    /// to the group once, and a choice already there wins.
    @Test func theChoiceMovesToTheGroupOnce() throws {
        let name = "PriceShownTests.\(UUID().uuidString)"
        let old = try #require(UserDefaults(suiteName: name + ".old"))
        let new = try #require(UserDefaults(suiteName: name + ".new"))
        defer {
            old.removePersistentDomain(forName: name + ".old")
            new.removePersistentDomain(forName: name + ".new")
        }
        #expect(PriceShown.stored(in: new) == PriceShown(fees: true, vat: true))
        old.set(false, forKey: PriceShown.feesKey)
        PriceShown.carryOver(from: old, to: new)
        #expect(PriceShown.stored(in: new) == PriceShown(fees: false, vat: true))
        old.set(true, forKey: PriceShown.feesKey)
        old.set(false, forKey: PriceShown.vatKey)
        PriceShown.carryOver(from: old, to: new)
        #expect(PriceShown.stored(in: new) == PriceShown(fees: false, vat: false))
    }
}
