import Testing
@testable import FTWKit

@Suite struct CarChargeTests {
    @Test func offersWhatCarsAreSoldWithInWholeAmps() {
        AppWords.$language.withValue(.en) {
            #expect(CarCharge.choices().map(\.label) == [
                "Not set", "3.7\u{00A0}kW, one phase", "7.4\u{00A0}kW, one phase", "7.4\u{00A0}kW, two phases", "11\u{00A0}kW, three phases", "22\u{00A0}kW, three phases",
            ])
        }
        for c in CarCharge.known { #expect(c.maxW % (230 * c.phases) == 0) }
    }

    @Test func saysItInSwedish() {
        AppWords.$language.withValue(.sv) {
            #expect(CarCharge(maxW: 7_360, phases: 2).label == "7,4\u{00A0}kW, två faser")
            #expect(CarCharge.unset.label == "Inte angivet")
        }
    }

    /// A value the box got elsewhere keeps a row of its own.
    @Test func keepsAValueTheBoxGotElsewhere() {
        let own = CarCharge(maxW: 6_600, phases: 1)
        #expect(CarCharge.choices(own).last == own)
        #expect(CarCharge.choices(CarCharge(maxW: 7_360, phases: 2)).count == 6)
        AppWords.$language.withValue(.en) {
            #expect(own.label == "6.6\u{00A0}kW, one phase")
        }
    }
}
